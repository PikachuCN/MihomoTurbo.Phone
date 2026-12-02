package com.mihomoturbo.phone.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.serializer

/**
 * 与内嵌 Go 核心通信的抽象网关。
 * 生产环境由 [NativeCoreGateway] 通过 JNI 调用 `libmihomocore.so`，
 * JVM 单元测试可注入 Fake 实现，无需依赖原生共享库。
 */
interface CoreGateway {
    val events: SharedFlow<CoreEvent>

    suspend fun init(
        dataDir: String,
        bundledGeoPath: String,
        vaultMasterKey: ByteArray?,
    ): Result<InitResult>

    suspend fun startCore(tunFd: Int): Result<ProxyRuntimeStatus>

    suspend fun stopCore(): Result<ProxyRuntimeStatus>

    suspend fun callRaw(method: String, payloadJson: String = "{}"): String
}

/**
 * 带请求参数的强类型挂起 RPC 调用（自动序列化请求并解包响应信封）。
 */
suspend inline fun <reified Req, reified Resp> CoreGateway.call(
    method: String,
    request: Req,
): Result<Resp> {
    val payloadJson = try {
        CoreJson.encodeToString(CoreJson.serializersModule.serializer<Req>(), request)
    } catch (t: Throwable) {
        return Result.failure(CoreRpcException("编码 RPC 参数失败 ($method): ${t.message ?: t.javaClass.simpleName}", t))
    }
    return callNoPayload(method, payloadJson)
}

/**
 * 无参（payload = "{}"）强类型挂起 RPC 调用。
 */
suspend inline fun <reified Resp> CoreGateway.call(
    method: String,
): Result<Resp> = callNoPayload(method, "{}")

/**
 * 使用原始 JSON 字符串发起 RPC 调用并解码为 [Resp]。
 */
suspend inline fun <reified Resp> CoreGateway.callNoPayload(
    method: String,
    payloadJson: String,
): Result<Resp> {
    val raw = try {
        callRaw(method, payloadJson)
    } catch (t: Throwable) {
        return Result.failure(CoreRpcException("执行内核方法失败 ($method): ${t.message ?: t.javaClass.simpleName}", t))
    }
    return decodeRpcEnvelope(raw)
}

/**
 * 单进程内嵌 Mihomo Go 核心的 JNI 桥接单例。
 *
 * 签名与 `core/cmd/androidlib/jni_android.c` 及 `android/app/proguard-rules.pro` 100% 对齐：
 * - Native 导出：`nativeInit`、`nativeCall`、`nativeStartCore`、`nativeStopCore`
 * - 静态回调：`onCoreEvent(String, String)`、`protectSocket(Int): Boolean`
 */
object CoreBridge {

    @Volatile
    var isNativeLoaded: Boolean = false
        private set

    @Volatile
    var nativeLoadError: String? = null
        private set

    /**
     * 由 [com.mihomoturbo.phone.service.MihomoVpnService] 注册的 `VpnService.protect(fd)` 回调。
     */
    @Volatile
    var socketProtector: ((Int) -> Boolean)? = null

    private val _events = MutableSharedFlow<CoreEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * 来自 Go 核心的异步事件流（proxy:status / proxy:traffic / proxy:logs / vpn:status / real_speed:peak）。
     */
    val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

    /**
     * 默认原生网关，可在单元测试中替换为 Fake 实现。
     */
    val nativeGateway: CoreGateway = NativeCoreGateway()

    init {
        try {
            System.loadLibrary("mihomocore")
            isNativeLoaded = true
            nativeLoadError = null
        } catch (err: UnsatisfiedLinkError) {
            isNativeLoaded = false
            nativeLoadError = err.message ?: "未找到 libmihomocore.so 原生内核库"
        } catch (err: Throwable) {
            isNativeLoaded = false
            nativeLoadError = err.message ?: err.javaClass.simpleName
        }
    }

    @JvmStatic
    external fun nativeInit(
        dataDir: String,
        bundledGeoPath: String,
        vaultMasterKey: ByteArray?,
    ): String

    @JvmStatic
    external fun nativeCall(
        method: String,
        payloadJson: String,
    ): String

    @JvmStatic
    external fun nativeStartCore(tunFd: Int): String

    @JvmStatic
    external fun nativeStopCore(): String

    /**
     * JNI 静态回调（签名 `(Ljava/lang/String;Ljava/lang/String;)V`），
     * 由 Go goroutine 通过 C 层 `mt_emit_core_event` 异步触发。
     */
    @JvmStatic
    fun onCoreEvent(eventType: String, payloadJson: String) {
        val event = parseCoreEvent(eventType, payloadJson)
        _events.tryEmit(event)
    }

    /**
     * JNI 静态回调（签名 `(I)Z`），
     * 由 Go `dialer.DefaultSocketHook` 调用，委托给 `VpnService.protect(fd)` 杜绝回环。
     */
    @JvmStatic
    fun protectSocket(fd: Int): Boolean {
        val protector = socketProtector ?: return true
        return try {
            protector(fd)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 便捷挂起 RPC 调用（运行在 Dispatchers.IO），供需要直接调 JNI 的调用方使用。
     */
    suspend inline fun <reified Req, reified Resp> call(
        method: String,
        request: Req,
    ): Result<Resp> = nativeGateway.call(method, request)

    /**
     * 无参便捷挂起 RPC 调用（运行在 Dispatchers.IO）。
     */
    suspend inline fun <reified Resp> call(
        method: String,
    ): Result<Resp> = nativeGateway.call(method)
}

/**
 * 基于 JNI [CoreBridge] 的 [CoreGateway] 默认实现，所有原生阻塞调用均派发到 [ioDispatcher]。
 */
class NativeCoreGateway(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CoreGateway {

    override val events: SharedFlow<CoreEvent>
        get() = CoreBridge.events

    override suspend fun init(
        dataDir: String,
        bundledGeoPath: String,
        vaultMasterKey: ByteArray?,
    ): Result<InitResult> = withContext(ioDispatcher) {
        if (!CoreBridge.isNativeLoaded) {
            return@withContext Result.failure(
                CoreRpcException(CoreBridge.nativeLoadError ?: "原生代理内核未加载"),
            )
        }
        val raw = try {
            CoreBridge.nativeInit(dataDir, bundledGeoPath, vaultMasterKey)
        } catch (t: Throwable) {
            return@withContext Result.failure(
                CoreRpcException("初始化原生代理内核失败: ${t.message ?: t.javaClass.simpleName}", t),
            )
        }
        decodeRpcEnvelope(raw)
    }

    override suspend fun startCore(tunFd: Int): Result<ProxyRuntimeStatus> = withContext(ioDispatcher) {
        if (!CoreBridge.isNativeLoaded) {
            return@withContext Result.failure(
                CoreRpcException(CoreBridge.nativeLoadError ?: "原生代理内核未加载"),
            )
        }
        val raw = try {
            CoreBridge.nativeStartCore(tunFd)
        } catch (t: Throwable) {
            return@withContext Result.failure(
                CoreRpcException("启动代理内核失败: ${t.message ?: t.javaClass.simpleName}", t),
            )
        }
        decodeRpcEnvelope(raw)
    }

    override suspend fun stopCore(): Result<ProxyRuntimeStatus> = withContext(ioDispatcher) {
        if (!CoreBridge.isNativeLoaded) {
            return@withContext Result.failure(
                CoreRpcException(CoreBridge.nativeLoadError ?: "原生代理内核未加载"),
            )
        }
        val raw = try {
            CoreBridge.nativeStopCore()
        } catch (t: Throwable) {
            return@withContext Result.failure(
                CoreRpcException("停止代理内核失败: ${t.message ?: t.javaClass.simpleName}", t),
            )
        }
        decodeRpcEnvelope(raw)
    }

    override suspend fun callRaw(method: String, payloadJson: String): String = withContext(ioDispatcher) {
        if (!CoreBridge.isNativeLoaded) {
            val msg = CoreBridge.nativeLoadError ?: "原生代理内核未加载"
            return@withContext CoreJson.encodeToString(
                RpcEnvelope.serializer(EmptyRequest.serializer()),
                RpcEnvelope(ok = false, data = null, error = msg),
            )
        }
        CoreBridge.nativeCall(method, payloadJson)
    }
}

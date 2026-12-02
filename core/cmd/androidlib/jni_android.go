//go:build android && cgo

package main

/*
#include <stdlib.h>

extern void mt_emit_core_event(const char *eventType, const char *payloadJson);
extern int mt_protect_socket(int fd);
*/
import "C"

import (
	"context"
	"encoding/json"
	"sync"
	"unsafe"

	"mihomoturbo-phone/core/bridge"
)

var (
	appOnce sync.Once
	appInst *bridge.App
)

func getApp() *bridge.App {
	appOnce.Do(func() {
		app := bridge.NewApp()
		app.SetEventEmitter(func(eventType, payloadJSON string) {
			cType := C.CString(eventType)
			cPayload := C.CString(payloadJSON)
			C.mt_emit_core_event(cType, cPayload)
			C.free(unsafe.Pointer(cType))
			C.free(unsafe.Pointer(cPayload))
		})
		app.SetSocketProtector(func(fd int) bool {
			return C.mt_protect_socket(C.int(fd)) != 0
		})
		appInst = app
	})
	return appInst
}

func marshalCEnvelope(data any, err error) *C.char {
	if err != nil {
		raw, _ := json.Marshal(struct {
			OK    bool   `json:"ok"`
			Error string `json:"error"`
		}{
			OK:    false,
			Error: err.Error(),
		})
		return C.CString(string(raw))
	}
	raw, mErr := json.Marshal(struct {
		OK   bool `json:"ok"`
		Data any  `json:"data"`
	}{
		OK:   true,
		Data: data,
	})
	if mErr != nil {
		return C.CString(`{"ok":false,"error":"序列化响应失败"}`)
	}
	return C.CString(string(raw))
}

//export goNativeInit
func goNativeInit(cDataDir *C.char, cBundledGeoPath *C.char, cMasterKey *C.char, keyLen C.int) *C.char {
	dataDir := ""
	if cDataDir != nil {
		dataDir = C.GoString(cDataDir)
	}
	bundledGeoPath := ""
	if cBundledGeoPath != nil {
		bundledGeoPath = C.GoString(cBundledGeoPath)
	}
	var masterKey []byte
	if cMasterKey != nil && keyLen > 0 {
		masterKey = C.GoBytes(unsafe.Pointer(cMasterKey), keyLen)
	}
	res, err := getApp().Init(dataDir, bundledGeoPath, masterKey)
	return marshalCEnvelope(res, err)
}

//export goNativeCall
func goNativeCall(cMethod *C.char, cPayload *C.char) *C.char {
	method := ""
	if cMethod != nil {
		method = C.GoString(cMethod)
	}
	payload := ""
	if cPayload != nil {
		payload = C.GoString(cPayload)
	}
	return C.CString(getApp().Dispatch(method, payload))
}

//export goNativeStartCore
func goNativeStartCore(cTunFd C.int) *C.char {
	status, err := getApp().StartCore(context.Background(), int(cTunFd))
	return marshalCEnvelope(status, err)
}

//export goNativeStopCore
func goNativeStopCore() *C.char {
	status, err := getApp().StopCore()
	return marshalCEnvelope(status, err)
}

func main() {}

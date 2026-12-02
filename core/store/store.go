package store

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

const (
	configFileName        = "config.json"
	subscriptionsFileName = "subscriptions.json"
	templatesFileName     = "sub_templates.json"
	realSpeedsFileName    = "real_speeds.json"
)

type subscriptionsFile struct {
	Subscriptions     []model.SubscriptionSource `json:"subscriptions"`
	Nodes             []model.ProxyNode          `json:"nodes"`
	RawNodeCount      int                        `json:"rawNodeCount"`
	DedupRemovedCount int                        `json:"dedupRemovedCount"`
	UpdatedAt         string                     `json:"updatedAt,omitempty"`
}

type templatesFile struct {
	Templates map[string]model.SubscriptionTemplate `json:"templates"`
}

type realSpeedsFile struct {
	Records   map[string]model.RealSpeedRecord `json:"records"`
	UpdatedAt string                           `json:"updatedAt,omitempty"`
}

// Store provides thread-safe atomic JSON persistence under a configurable data root directory
// (e.g. Android filesDir/data/).
type Store struct {
	mu      sync.RWMutex
	dataDir string

	config        model.MobileConfig
	subscriptions []model.SubscriptionSource
	nodes         []model.ProxyNode
	rawNodeCount  int
	dedupRemoved  int
	templates     map[string]model.SubscriptionTemplate
	realSpeeds    map[string]model.RealSpeedRecord
}

// New opens or initializes a Store rooted at dataDir.
func New(dataDir string) (*Store, error) {
	dir := strings.TrimSpace(dataDir)
	if dir == "" {
		dir = "./data"
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return nil, fmt.Errorf("store: create data dir %s: %w", dir, err)
	}

	s := &Store{
		dataDir:       dir,
		config:        model.DefaultMobileConfig(),
		subscriptions: []model.SubscriptionSource{},
		nodes:         []model.ProxyNode{},
		templates:     map[string]model.SubscriptionTemplate{},
		realSpeeds:    map[string]model.RealSpeedRecord{},
	}

	if err := s.loadConfig(); err != nil {
		return nil, err
	}
	if err := s.loadSubscriptions(); err != nil {
		return nil, err
	}
	if err := s.loadTemplates(); err != nil {
		return nil, err
	}
	if err := s.loadRealSpeeds(); err != nil {
		return nil, err
	}
	return s, nil
}

// DataDir returns the root directory used for JSON persistence.
func (s *Store) DataDir() string {
	return s.dataDir
}

func (s *Store) configPath() string        { return filepath.Join(s.dataDir, configFileName) }
func (s *Store) subscriptionsPath() string { return filepath.Join(s.dataDir, subscriptionsFileName) }
func (s *Store) templatesPath() string     { return filepath.Join(s.dataDir, templatesFileName) }
func (s *Store) realSpeedsPath() string    { return filepath.Join(s.dataDir, realSpeedsFileName) }

// --- Config ---

// GetConfig returns a defensive copy of MobileConfig.
func (s *Store) GetConfig() model.MobileConfig {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return model.CloneMobileConfig(s.config)
}

// SaveConfig normalizes, saves, and returns the updated MobileConfig.
func (s *Store) SaveConfig(cfg model.MobileConfig) (model.MobileConfig, error) {
	next := model.CloneMobileConfig(cfg)
	model.NormalizeMobileConfig(&next)

	s.mu.Lock()
	defer s.mu.Unlock()
	if err := writeJSONAtomic(s.configPath(), next); err != nil {
		return model.MobileConfig{}, err
	}
	s.config = next
	return model.CloneMobileConfig(next), nil
}

// UpdateConfig atomically mutates MobileConfig and persists config.json.
func (s *Store) UpdateConfig(fn func(cfg *model.MobileConfig) error) (model.MobileConfig, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	working := model.CloneMobileConfig(s.config)
	if err := fn(&working); err != nil {
		return model.CloneMobileConfig(s.config), err
	}
	model.NormalizeMobileConfig(&working)
	if err := writeJSONAtomic(s.configPath(), working); err != nil {
		return model.CloneMobileConfig(s.config), err
	}
	s.config = working
	return model.CloneMobileConfig(working), nil
}

// SetSelectedNode records the selected proxy for groupName and persists config.json.
func (s *Store) SetSelectedNode(groupName, proxyName string) (model.MobileConfig, error) {
	g := strings.TrimSpace(groupName)
	p := strings.TrimSpace(proxyName)
	if g == "" || p == "" {
		return s.GetConfig(), errors.New("store: groupName and proxyName must not be empty")
	}
	return s.UpdateConfig(func(cfg *model.MobileConfig) error {
		if cfg.SelectedNodes == nil {
			cfg.SelectedNodes = map[string]string{}
		}
		cfg.SelectedNodes[g] = p
		return nil
	})
}

func (s *Store) loadConfig() error {
	raw, err := os.ReadFile(s.configPath())
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("store: read config: %w", err)
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}
	loaded := model.DefaultMobileConfig()
	if err := json.Unmarshal(raw, &loaded); err != nil {
		return fmt.Errorf("store: decode config: %w", err)
	}
	model.NormalizeMobileConfig(&loaded)
	s.config = loaded
	return nil
}

// --- Subscriptions & Nodes ---

// ListSubscriptions returns defensive copies of all saved subscription sources.
func (s *Store) ListSubscriptions() []model.SubscriptionSource {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]model.SubscriptionSource, len(s.subscriptions))
	copy(out, s.subscriptions)
	for i := range out {
		if tpl, ok := s.templates[out[i].ID]; ok && len(tpl.ProxyGroups) > 0 {
			out[i].HasTemplate = true
		}
	}
	return out
}

// GetSubscription returns one subscription source by ID.
func (s *Store) GetSubscription(id string) (model.SubscriptionSource, bool) {
	id = strings.TrimSpace(id)
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, sub := range s.subscriptions {
		if sub.ID == id {
			if tpl, ok := s.templates[sub.ID]; ok && len(tpl.ProxyGroups) > 0 {
				sub.HasTemplate = true
			}
			return sub, true
		}
	}
	return model.SubscriptionSource{}, false
}

// ListNodes returns deep copies of all deduplicated proxy nodes.
func (s *Store) ListNodes() []model.ProxyNode {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return cloneProxyNodes(s.nodes)
}

// SubscriptionCounts returns rawNodeCount and dedupRemovedCount.
func (s *Store) SubscriptionCounts() (rawCount, dedupRemoved int) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.rawNodeCount, s.dedupRemoved
}

// SaveSubscriptionsAndNodes atomically persists both subscription sources and deduplicated nodes.
func (s *Store) SaveSubscriptionsAndNodes(
	subs []model.SubscriptionSource,
	nodes []model.ProxyNode,
	rawCount, removedCount int,
) error {
	subsCopy := make([]model.SubscriptionSource, len(subs))
	copy(subsCopy, subs)
	nodesCopy := cloneProxyNodes(nodes)

	s.mu.Lock()
	defer s.mu.Unlock()

	doc := subscriptionsFile{
		Subscriptions:     subsCopy,
		Nodes:             nodesCopy,
		RawNodeCount:      rawCount,
		DedupRemovedCount: removedCount,
		UpdatedAt:         time.Now().Format(time.RFC3339),
	}
	if err := writeJSONAtomic(s.subscriptionsPath(), doc); err != nil {
		return err
	}
	s.subscriptions = subsCopy
	s.nodes = nodesCopy
	s.rawNodeCount = rawCount
	s.dedupRemoved = removedCount
	return nil
}

// UpsertSubscription inserts or updates one subscription source and persists subscriptions.json.
func (s *Store) UpsertSubscription(src model.SubscriptionSource) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	next := make([]model.SubscriptionSource, len(s.subscriptions))
	copy(next, s.subscriptions)
	updated := false
	for i := range next {
		if next[i].ID == src.ID {
			next[i] = src
			updated = true
			break
		}
	}
	if !updated {
		next = append(next, src)
	}

	doc := subscriptionsFile{
		Subscriptions:     next,
		Nodes:             s.nodes,
		RawNodeCount:      s.rawNodeCount,
		DedupRemovedCount: s.dedupRemoved,
		UpdatedAt:         time.Now().Format(time.RFC3339),
	}
	if err := writeJSONAtomic(s.subscriptionsPath(), doc); err != nil {
		return err
	}
	s.subscriptions = next
	return nil
}

// DeleteSubscription removes a subscription source by ID and persists subscriptions.json.
func (s *Store) DeleteSubscription(id string) (bool, error) {
	id = strings.TrimSpace(id)
	s.mu.Lock()
	defer s.mu.Unlock()

	next := make([]model.SubscriptionSource, 0, len(s.subscriptions))
	found := false
	for _, sub := range s.subscriptions {
		if sub.ID == id {
			found = true
			continue
		}
		next = append(next, sub)
	}
	if !found {
		return false, nil
	}

	doc := subscriptionsFile{
		Subscriptions:     next,
		Nodes:             s.nodes,
		RawNodeCount:      s.rawNodeCount,
		DedupRemovedCount: s.dedupRemoved,
		UpdatedAt:         time.Now().Format(time.RFC3339),
	}
	if err := writeJSONAtomic(s.subscriptionsPath(), doc); err != nil {
		return false, err
	}
	s.subscriptions = next
	return true, nil
}

func (s *Store) loadSubscriptions() error {
	raw, err := os.ReadFile(s.subscriptionsPath())
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("store: read subscriptions: %w", err)
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}
	var doc subscriptionsFile
	if err := json.Unmarshal(raw, &doc); err != nil {
		return fmt.Errorf("store: decode subscriptions: %w", err)
	}
	if doc.Subscriptions == nil {
		doc.Subscriptions = []model.SubscriptionSource{}
	}
	if doc.Nodes == nil {
		doc.Nodes = []model.ProxyNode{}
	}
	s.subscriptions = doc.Subscriptions
	s.nodes = doc.Nodes
	s.rawNodeCount = doc.RawNodeCount
	s.dedupRemoved = doc.DedupRemovedCount
	return nil
}

// --- Subscription Templates ---

// GetTemplate returns a deep copy of the cached SubscriptionTemplate for sourceID.
func (s *Store) GetTemplate(sourceID string) (model.SubscriptionTemplate, bool) {
	id := strings.TrimSpace(sourceID)
	if id == "" {
		return model.SubscriptionTemplate{}, false
	}
	s.mu.RLock()
	tpl, ok := s.templates[id]
	s.mu.RUnlock()
	if !ok {
		return model.SubscriptionTemplate{}, false
	}
	return CloneTemplate(tpl), true
}

// ListTemplates returns all cached templates in deterministic order.
func (s *Store) ListTemplates() []model.SubscriptionTemplate {
	s.mu.RLock()
	out := make([]model.SubscriptionTemplate, 0, len(s.templates))
	for _, tpl := range s.templates {
		out = append(out, CloneTemplate(tpl))
	}
	s.mu.RUnlock()

	sort.Slice(out, func(i, j int) bool {
		if out[i].SourceName != out[j].SourceName {
			return out[i].SourceName < out[j].SourceName
		}
		return out[i].SourceID < out[j].SourceID
	})
	return out
}

// TemplateSummaries returns lightweight summaries of all cached templates.
func (s *Store) TemplateSummaries() []model.SubscriptionTemplateSummary {
	list := s.ListTemplates()
	out := make([]model.SubscriptionTemplateSummary, 0, len(list))
	for _, tpl := range list {
		names := make([]string, 0, len(tpl.ProxyGroups))
		for _, g := range tpl.ProxyGroups {
			if n := strings.TrimSpace(g.Name); n != "" {
				names = append(names, n)
			}
		}
		out = append(out, model.SubscriptionTemplateSummary{
			SourceID:   tpl.SourceID,
			SourceName: tpl.SourceName,
			GroupCount: len(tpl.ProxyGroups),
			RuleCount:  len(tpl.Rules),
			GroupNames: names,
			UpdatedAt:  tpl.UpdatedAt,
		})
	}
	return out
}

// UpsertTemplate saves one SubscriptionTemplate atomically to sub_templates.json.
func (s *Store) UpsertTemplate(tpl model.SubscriptionTemplate) error {
	clean := CloneTemplate(tpl)
	clean.SourceID = strings.TrimSpace(clean.SourceID)
	clean.SourceName = strings.TrimSpace(clean.SourceName)
	if clean.SourceID == "" {
		return errors.New("store: template sourceId must not be empty")
	}
	if clean.UpdatedAt == "" {
		clean.UpdatedAt = time.Now().Format(time.RFC3339)
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	next := make(map[string]model.SubscriptionTemplate, len(s.templates)+1)
	for k, v := range s.templates {
		next[k] = CloneTemplate(v)
	}
	next[clean.SourceID] = clean
	if err := writeJSONAtomic(s.templatesPath(), templatesFile{Templates: next}); err != nil {
		return err
	}
	s.templates = next
	return nil
}

// DeleteTemplate removes one cached template by sourceID and persists sub_templates.json.
func (s *Store) DeleteTemplate(sourceID string) error {
	id := strings.TrimSpace(sourceID)
	if id == "" {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, exists := s.templates[id]; !exists {
		return nil
	}
	next := make(map[string]model.SubscriptionTemplate, len(s.templates))
	for k, v := range s.templates {
		if k != id {
			next[k] = CloneTemplate(v)
		}
	}
	if err := writeJSONAtomic(s.templatesPath(), templatesFile{Templates: next}); err != nil {
		return err
	}
	s.templates = next
	return nil
}

func (s *Store) loadTemplates() error {
	raw, err := os.ReadFile(s.templatesPath())
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("store: read templates: %w", err)
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}
	var doc templatesFile
	if err := json.Unmarshal(raw, &doc); err != nil {
		return fmt.Errorf("store: decode templates: %w", err)
	}
	loaded := make(map[string]model.SubscriptionTemplate, len(doc.Templates))
	for id, tpl := range doc.Templates {
		if strings.TrimSpace(tpl.SourceID) == "" {
			tpl.SourceID = strings.TrimSpace(id)
		}
		if tpl.SourceID != "" && len(tpl.ProxyGroups) > 0 {
			loaded[tpl.SourceID] = CloneTemplate(tpl)
		}
	}
	s.templates = loaded
	return nil
}

// --- Real Speeds ---

// AllRealSpeeds returns a copy of all recorded passive peak speeds keyed by NodeID.
func (s *Store) AllRealSpeeds() map[string]model.RealSpeedRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make(map[string]model.RealSpeedRecord, len(s.realSpeeds))
	for k, v := range s.realSpeeds {
		out[k] = v
	}
	return out
}

// GetRealSpeed returns the recorded passive peak speed for nodeID.
func (s *Store) GetRealSpeed(nodeID string) (model.RealSpeedRecord, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	rec, ok := s.realSpeeds[strings.TrimSpace(nodeID)]
	return rec, ok
}

// ApplyRealSpeed updates the persisted peak speed for nodeID upward if observed exceeds threshold.
func (s *Store) ApplyRealSpeed(nodeID, proxyName string, dlMbps, ulMbps float64, observedAt string) (model.RealSpeedRecord, bool, error) {
	id := strings.TrimSpace(nodeID)
	if id == "" {
		return model.RealSpeedRecord{}, false, nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()

	cur := s.realSpeeds[id]
	cur.NodeID = id
	if strings.TrimSpace(proxyName) != "" {
		cur.ProxyName = strings.TrimSpace(proxyName)
	}
	next, improved := model.ApplyRealSpeedPeak(cur, dlMbps, ulMbps, observedAt)
	if !improved {
		return cur, false, nil
	}
	nextMap := make(map[string]model.RealSpeedRecord, len(s.realSpeeds)+1)
	for k, v := range s.realSpeeds {
		nextMap[k] = v
	}
	nextMap[id] = next
	doc := realSpeedsFile{
		Records:   nextMap,
		UpdatedAt: time.Now().Format(time.RFC3339),
	}
	if err := writeJSONAtomic(s.realSpeedsPath(), doc); err != nil {
		return cur, false, err
	}
	s.realSpeeds = nextMap
	return next, true, nil
}

// ResetRealSpeeds clears all recorded passive peak speeds (or a single nodeID if non-empty).
func (s *Store) ResetRealSpeeds(nodeID string) error {
	target := strings.TrimSpace(nodeID)
	s.mu.Lock()
	defer s.mu.Unlock()

	nextMap := make(map[string]model.RealSpeedRecord)
	if target != "" {
		for k, v := range s.realSpeeds {
			if k != target {
				nextMap[k] = v
			}
		}
	}
	doc := realSpeedsFile{
		Records:   nextMap,
		UpdatedAt: time.Now().Format(time.RFC3339),
	}
	if err := writeJSONAtomic(s.realSpeedsPath(), doc); err != nil {
		return err
	}
	s.realSpeeds = nextMap
	return nil
}

func (s *Store) loadRealSpeeds() error {
	raw, err := os.ReadFile(s.realSpeedsPath())
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("store: read real speeds: %w", err)
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}
	var doc realSpeedsFile
	if err := json.Unmarshal(raw, &doc); err != nil {
		return fmt.Errorf("store: decode real speeds: %w", err)
	}
	if doc.Records == nil {
		doc.Records = map[string]model.RealSpeedRecord{}
	}
	s.realSpeeds = doc.Records
	return nil
}

// --- Helpers ---

// CloneTemplate returns a deep copy of tpl with independent slices.
func CloneTemplate(tpl model.SubscriptionTemplate) model.SubscriptionTemplate {
	cp := tpl
	cp.ProxyGroups = make([]model.SubscriptionProxyGroup, len(tpl.ProxyGroups))
	for i, g := range tpl.ProxyGroups {
		gc := g
		if g.Proxies != nil {
			gc.Proxies = append([]string(nil), g.Proxies...)
		}
		if g.Use != nil {
			gc.Use = append([]string(nil), g.Use...)
		}
		cp.ProxyGroups[i] = gc
	}
	if tpl.Rules != nil {
		cp.Rules = append([]string(nil), tpl.Rules...)
	}
	return cp
}

func cloneProxyNodes(in []model.ProxyNode) []model.ProxyNode {
	if len(in) == 0 {
		return []model.ProxyNode{}
	}
	raw, err := json.Marshal(in)
	if err != nil {
		out := make([]model.ProxyNode, len(in))
		copy(out, in)
		return out
	}
	var out []model.ProxyNode
	if err := json.Unmarshal(raw, &out); err != nil {
		out = make([]model.ProxyNode, len(in))
		copy(out, in)
	}
	return out
}

func writeJSONAtomic(path string, v any) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return fmt.Errorf("store: mkdir %s: %w", dir, err)
	}
	data, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return fmt.Errorf("store: encode %s: %w", filepath.Base(path), err)
	}
	data = append(data, '\n')

	tmpFile, err := os.CreateTemp(dir, "."+filepath.Base(path)+"-*.tmp")
	if err != nil {
		return fmt.Errorf("store: create temp file: %w", err)
	}
	tmpPath := tmpFile.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpPath)
		}
	}()

	if _, err := tmpFile.Write(data); err != nil {
		_ = tmpFile.Close()
		return fmt.Errorf("store: write temp file: %w", err)
	}
	if err := tmpFile.Sync(); err != nil {
		_ = tmpFile.Close()
		return fmt.Errorf("store: sync temp file: %w", err)
	}
	if err := tmpFile.Close(); err != nil {
		return fmt.Errorf("store: close temp file: %w", err)
	}

	if err := os.Rename(tmpPath, path); err != nil {
		if wErr := os.WriteFile(path, data, 0o644); wErr != nil {
			return fmt.Errorf("store: save %s: %w", path, wErr)
		}
		return nil
	}
	cleanup = false
	return nil
}

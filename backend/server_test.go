package main

import (
	"bytes"
	"database/sql"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
)

func newTestServer(t *testing.T) (*Server, *Store) {
	t.Helper()
	dbPath := filepath.Join(t.TempDir(), "test.db")
	store, err := OpenStore(dbPath)
	if err != nil {
		t.Fatalf("OpenStore: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	srv := NewServer(store, NewDistributorClient(""))
	return srv, store
}

func TestNormalizeCategory(t *testing.T) {
	cases := []struct {
		raw  string
		desc string
		want string
	}{
		{"Fixed Inductors", "220uH SMD Inductor", "Inductors"},
		{"Regulátory spínacího napětí", "mN 2x S w/ Boost & Inv Ch Pumps", "ICs & Power"},
		{"Multilayer Ceramic Capacitors MLCC", "100nF 0402", "Capacitors"},
		{"Chip Resistor - Surface Mount", "10k 1%", "Resistors"},
		{"Display Backlights", "Optoelectronics", "Diodes & Opto"},
		{"", "STM32F405 ARM MCU", "Microcontrollers"},
	}

	for _, tc := range cases {
		if got := NormalizeCategory(tc.raw, tc.desc); got != tc.want {
			t.Errorf("NormalizeCategory(%q, %q) = %q, want %q", tc.raw, tc.desc, got, tc.want)
		}
	}
}

func TestExtractComponentValue(t *testing.T) {
	cases := []struct {
		name     string
		category string
		desc     string
		mpn      string
		params   []ParamPair
		want     string
	}{
		{
			name:     "LCSC resistor from paramVOList",
			category: "Resistors",
			desc:     "20mΩ 3W Ceramic resistor ±1%",
			mpn:      "HoCS1225-3W-20mR-1%-TCR200",
			params:   []ParamPair{{Name: "Power(Watts)", Value: "3W"}, {Name: "Resistance", Value: "20mΩ"}},
			want:     "20mΩ",
		},
		{
			name:     "LCSC inductor ignores DCR param and picks Inductance",
			category: "Inductors",
			desc:     "350mA 220uH ±10% 350mA 1.57Ω Unshielded Inductor SMD",
			mpn:      "SCD0504T-221K-N",
			params:   []ParamPair{{Name: "DC Resistance(DCR)", Value: "1.57Ω"}, {Name: "Inductance", Value: "220uH"}},
			want:     "220uH",
		},
		{
			name:     "Mouser capacitor from CSV description",
			category: "Capacitors",
			desc:     "Vícevrstvé keramické kondenzátory MLCC – pro povrchovou montáž SMD, SMT CAP ,MIDHIGH VOL,0603,100V,X7R,0.033UF+ / -10%,T&R",
			mpn:      "HMK107B7333KA-T",
			want:     "0.033uF",
		},
		{
			name:     "Resistor shorthand kOhm",
			category: "Resistors",
			desc:     "Chip Resistor 4.7k ±1% 0603 100mW",
			want:     "4.7kΩ",
		},
		{
			name:     "Resistor megaohm preserves uppercase M",
			category: "Resistors",
			desc:     "Thick Film Resistor 1.5MΩ ±5% 0402",
			want:     "1.5MΩ",
		},
		{
			name:     "Resistor RKM notation",
			category: "Resistors",
			desc:     "SMD Resistor 4R7 1%",
			want:     "4.7Ω",
		},
		{
			name:     "Resistor from hyphenated MPN fallback",
			category: "Resistors",
			desc:     "Ceramic chip resistor",
			mpn:      "HoCS1225-3W-20mR-1%-TCR200",
			want:     "20mΩ",
		},
		{
			name:     "Capacitor picofarads",
			category: "Capacitors",
			desc:     "22 pF 50V C0G 0402 MLCC",
			want:     "22pF",
		},
		{
			name:     "Capacitor microfarad unicode",
			category: "Capacitors",
			desc:     "10µF 25V X5R 0805",
			want:     "10uF",
		},
		{
			name:     "Inductor from text ignores DCR ohms",
			category: "Inductors",
			desc:     "350mA 220uH ±10% 1.57Ω Unshielded Inductor",
			want:     "220uH",
		},
		{
			name:     "IC returns empty even if description mentions uF or Ohm",
			category: "ICs & Power",
			desc:     "Dual charge pump 10uF output 20mΩ RDS(on)",
			want:     "",
		},
		{
			name:     "Microcontroller returns empty",
			category: "Microcontrollers",
			desc:     "ARM Cortex-M4 168MHz 1MB Flash",
			want:     "",
		},
		{
			name:     "Connector returns empty",
			category: "Connectors",
			desc:     "USB Type-C 16-pin receptacle",
			want:     "",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := ExtractComponentValue(tc.category, tc.desc, tc.mpn, tc.params); got != tc.want {
				t.Errorf("ExtractComponentValue(%q, %q, %q) = %q, want %q", tc.category, tc.desc, tc.mpn, got, tc.want)
			}
		})
	}
}

func TestSchemaMigrationBackfillsPassiveValues(t *testing.T) {
	dbPath := filepath.Join(t.TempDir(), "legacy.db")
	rawDB, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatalf("open sqlite: %v", err)
	}
	_, err = rawDB.Exec(`
		CREATE TABLE components (
			id INTEGER PRIMARY KEY AUTOINCREMENT,
			source TEXT NOT NULL,
			scanned_code TEXT NOT NULL,
			mfr_part_number TEXT NOT NULL DEFAULT '',
			distributor_part_number TEXT NOT NULL DEFAULT '',
			manufacturer TEXT NOT NULL DEFAULT '',
			category TEXT NOT NULL DEFAULT 'Uncategorized',
			subcategory TEXT NOT NULL DEFAULT '',
			package_type TEXT NOT NULL DEFAULT '',
			description TEXT NOT NULL DEFAULT '',
			datasheet_url TEXT NOT NULL DEFAULT '',
			product_url TEXT NOT NULL DEFAULT '',
			quantity INTEGER NOT NULL DEFAULT 0,
			location TEXT NOT NULL DEFAULT '',
			notes TEXT NOT NULL DEFAULT '',
			created_at TEXT NOT NULL,
			updated_at TEXT NOT NULL
		);
		INSERT INTO components (source, scanned_code, mfr_part_number, category, description, quantity, created_at, updated_at)
		VALUES
			('LCSC', 'C5123644', 'HoCS1225-3W-20mR-1%-TCR200', 'Resistors', '20mΩ 3W Ceramic resistor ±1%', 4, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
			('MOUSER', 'HMK107B7333KA-T', 'HMK107B7333KA-T', 'Capacitors', 'CAP ,MIDHIGH VOL,0603,100V,X7R,0.033UF+ / -10%,T&R', 5, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
			('LCSC', 'C280622', 'SCD0504T-221K-N', 'Inductors', '350mA 220uH ±10% 1.57Ω Inductor', 9, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
			('MOUSER', 'STM32F405', 'STM32F405RGT6', 'Microcontrollers', 'ARM MCU 168MHz 10uF decouple', 2, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');
	`)
	_ = rawDB.Close()
	if err != nil {
		t.Fatalf("seed legacy db: %v", err)
	}

	store, err := OpenStore(dbPath)
	if err != nil {
		t.Fatalf("OpenStore on legacy db: %v", err)
	}
	defer store.Close()

	items, err := store.ListComponents(ListFilter{Sort: "scanned_code", Dir: "asc"})
	if err != nil {
		t.Fatalf("ListComponents: %v", err)
	}
	gotByCode := map[string]string{}
	for _, it := range items {
		gotByCode[it.ScannedCode] = it.Value
	}
	wantByCode := map[string]string{
		"C5123644":        "20mΩ",
		"HMK107B7333KA-T": "0.033uF",
		"C280622":         "220uH",
		"STM32F405":       "",
	}
	for code, want := range wantByCode {
		if got := gotByCode[code]; got != want {
			t.Errorf("backfilled value for %s = %q, want %q", code, got, want)
		}
	}
}

func TestStoreUpsertSearchFilterAndUpdate(t *testing.T) {
	_, store := newTestServer(t)

	// Initial insert
	c1, created, err := store.UpsertComponent(UpsertComponentInput{
		Source:                 "LCSC",
		ScannedCode:            "C280622",
		ManufacturerPartNumber: "SCD0504T-221K-N",
		DistributorPartNumber:  "C280622",
		Manufacturer:           "Chilisin",
		Category:               "Fixed Inductors",
		PackageType:            "SMD",
		Description:            "220uH 350mA 1.57 Ohm Unshielded Inductor",
		Quantity:               10,
		Location:               "B2",
	})
	if err != nil || !created {
		t.Fatalf("first insert failed: created=%v err=%v", created, err)
	}
	if c1.Category != "Inductors" {
		t.Fatalf("expected normalized category Inductors, got %q", c1.Category)
	}
	if c1.Value != "220uH" {
		t.Fatalf("expected auto-extracted value 220uH, got %q", c1.Value)
	}
	if c1.Quantity != 10 {
		t.Fatalf("expected qty 10, got %d", c1.Quantity)
	}

	// Re-scanning same code adds quantity by default
	c1Updated, created, err := store.UpsertComponent(UpsertComponentInput{
		Source:      "LCSC",
		ScannedCode: "c280622",
		Quantity:    15,
	})
	if err != nil || created {
		t.Fatalf("upsert add failed: created=%v err=%v", created, err)
	}
	if c1Updated.ID != c1.ID || c1Updated.Quantity != 25 {
		t.Fatalf("expected id=%d qty=25, got id=%d qty=%d", c1.ID, c1Updated.ID, c1Updated.Quantity)
	}

	// Insert Mouser part with 0 stock (IC should have empty value)
	ic, _, err := store.UpsertComponent(UpsertComponentInput{
		Source:                 "MOUSER",
		ScannedCode:            "LTC3265EDHC#PBF",
		ManufacturerPartNumber: "LTC3265EDHC#PBF",
		DistributorPartNumber:  "584-LTC3265EDHC#PBF",
		Manufacturer:           "Analog Devices",
		Category:               "Regulátory spínacího napětí",
		Description:            "Dual charge pump",
		Quantity:               0,
	})
	if err != nil {
		t.Fatalf("insert mouser failed: %v", err)
	}
	if ic.Value != "" {
		t.Fatalf("expected empty value for IC, got %q", ic.Value)
	}

	// Multi-token search
	found, err := store.ListComponents(ListFilter{Query: "chilisin 220uh"})
	if err != nil {
		t.Fatalf("search failed: %v", err)
	}
	if len(found) != 1 || found[0].ScannedCode != "C280622" {
		t.Fatalf("expected C280622 from multi-token search, got %+v", found)
	}

	// Category filter
	byCat, err := store.ListComponents(ListFilter{Category: "ICs & Power"})
	if err != nil || len(byCat) != 1 || byCat[0].ScannedCode != "LTC3265EDHC#PBF" {
		t.Fatalf("category filter failed: len=%d err=%v", len(byCat), err)
	}

	// Stock filter
	zeroStock, err := store.ListComponents(ListFilter{InStock: "zero"})
	if err != nil || len(zeroStock) != 1 || zeroStock[0].ScannedCode != "LTC3265EDHC#PBF" {
		t.Fatalf("zero stock filter failed: len=%d err=%v", len(zeroStock), err)
	}

	// Delta update clamps at 0
	delta := -100
	clamped, err := store.UpdateComponent(c1.ID, UpdateComponentInput{QuantityDelta: &delta})
	if err != nil || clamped.Quantity != 0 {
		t.Fatalf("delta clamp failed: qty=%d err=%v", clamped.Quantity, err)
	}
}

func TestHTTPAPIEndpointsAndFrontend(t *testing.T) {
	srv, _ := newTestServer(t)
	h := srv.Handler()

	// Health
	req := httptest.NewRequest(http.MethodGet, "/api/health", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/health status = %d", rec.Code)
	}

	// Create component
	body := `{"source":"LCSC","scannedCode":"C280622","manufacturer":"Chilisin","manufacturerPartNumber":"SCD0504T-221K-N","category":"Fixed Inductors","quantity":12}`
	req = httptest.NewRequest(http.MethodPost, "/api/components", strings.NewReader(body))
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusCreated {
		t.Fatalf("POST /api/components status = %d body = %s", rec.Code, rec.Body.String())
	}

	var createResp struct {
		Component Component `json:"component"`
		Created   bool      `json:"created"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &createResp); err != nil {
		t.Fatalf("unmarshal create response: %v", err)
	}
	if !createResp.Created || createResp.Component.Quantity != 12 {
		t.Fatalf("unexpected create response: %+v", createResp)
	}

	// List components
	req = httptest.NewRequest(http.MethodGet, "/api/components?q=C280622", nil)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/components status = %d", rec.Code)
	}
	var listResp struct {
		Components []Component `json:"components"`
		TotalItems int         `json:"totalItems"`
		TotalUnits int         `json:"totalUnits"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &listResp); err != nil {
		t.Fatalf("unmarshal list: %v", err)
	}
	if listResp.TotalItems != 1 || listResp.TotalUnits != 12 {
		t.Fatalf("unexpected list response: %+v", listResp)
	}

	// Patch quantity
	patchBody := bytes.NewBufferString(`{"quantity": 20, "location": "D4"}`)
	req = httptest.NewRequest(http.MethodPatch, "/api/components/1", patchBody)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("PATCH /api/components/1 status = %d body = %s", rec.Code, rec.Body.String())
	}

	// Embedded monochrome web UI serves cleanly
	req = httptest.NewRequest(http.MethodGet, "/", nil)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "search-input") {
		t.Fatalf("GET / failed: status=%d", rec.Code)
	}

	// Delete component
	req = httptest.NewRequest(http.MethodDelete, "/api/components/1", nil)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusNoContent {
		t.Fatalf("DELETE /api/components/1 status = %d", rec.Code)
	}
}

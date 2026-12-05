package main

import (
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

type Component struct {
	ID                    int64  `json:"id"`
	Source                string `json:"source"`
	ScannedCode           string `json:"scannedCode"`
	ManufacturerPartNumber string `json:"manufacturerPartNumber"`
	DistributorPartNumber string `json:"distributorPartNumber"`
	Manufacturer          string `json:"manufacturer"`
	Category              string `json:"category"`
	Subcategory           string `json:"subcategory"`
	Value                 string `json:"value"`
	PackageType           string `json:"packageType"`
	Description           string `json:"description"`
	DatasheetURL          string `json:"datasheetUrl"`
	ProductURL            string `json:"productUrl"`
	Quantity              int    `json:"quantity"`
	Location              string `json:"location"`
	Notes                 string `json:"notes"`
	CreatedAt             string `json:"createdAt"`
	UpdatedAt             string `json:"updatedAt"`
}

type UpsertComponentInput struct {
	Source                 string `json:"source"`
	ScannedCode            string `json:"scannedCode"`
	ManufacturerPartNumber string `json:"manufacturerPartNumber"`
	DistributorPartNumber  string `json:"distributorPartNumber"`
	Manufacturer           string `json:"manufacturer"`
	Category               string `json:"category"`
	Subcategory            string `json:"subcategory"`
	Value                  string `json:"value"`
	PackageType            string `json:"packageType"`
	Description            string `json:"description"`
	DatasheetURL           string `json:"datasheetUrl"`
	ProductURL             string `json:"productUrl"`
	Quantity               int    `json:"quantity"`
	Location               string `json:"location"`
	Notes                  string `json:"notes"`
	Mode                   string `json:"mode"` // "add" (default) or "set"
}

type UpdateComponentInput struct {
	ManufacturerPartNumber *string `json:"manufacturerPartNumber"`
	DistributorPartNumber  *string `json:"distributorPartNumber"`
	Manufacturer           *string `json:"manufacturer"`
	Category               *string `json:"category"`
	Subcategory            *string `json:"subcategory"`
	Value                  *string `json:"value"`
	PackageType            *string `json:"packageType"`
	Description            *string `json:"description"`
	DatasheetURL           *string `json:"datasheetUrl"`
	ProductURL             *string `json:"productUrl"`
	Quantity               *int    `json:"quantity"`
	QuantityDelta          *int    `json:"quantityDelta"`
	Location               *string `json:"location"`
	Notes                  *string `json:"notes"`
}

type ListFilter struct {
	Query    string
	Category string
	Source   string
	InStock  string // "", "true", "zero"
	Sort     string
	Dir      string
}

type CategorySummary struct {
	Name       string `json:"name"`
	ItemCount  int    `json:"itemCount"`
	TotalUnits int    `json:"totalUnits"`
}

type Store struct {
	db *sql.DB
}

var ErrNotFound = errors.New("component not found")

func OpenStore(dbPath string) (*Store, error) {
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}

	// Single writer connection prevents SQLITE_BUSY under concurrent requests.
	db.SetMaxOpenConns(1)

	if err := initSchema(db); err != nil {
		_ = db.Close()
		return nil, err
	}

	return &Store{db: db}, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func initSchema(db *sql.DB) error {
	const schema = `
PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS components (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	source TEXT NOT NULL,
	scanned_code TEXT NOT NULL,
	mfr_part_number TEXT NOT NULL DEFAULT '',
	distributor_part_number TEXT NOT NULL DEFAULT '',
	manufacturer TEXT NOT NULL DEFAULT '',
	category TEXT NOT NULL DEFAULT 'Uncategorized',
	subcategory TEXT NOT NULL DEFAULT '',
	value TEXT NOT NULL DEFAULT '',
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

CREATE UNIQUE INDEX IF NOT EXISTS idx_components_source_code
	ON components (UPPER(source), UPPER(scanned_code));

CREATE INDEX IF NOT EXISTS idx_components_category
	ON components (category);
`
	if _, err := db.Exec(schema); err != nil {
		return fmt.Errorf("init schema: %w", err)
	}
	if err := ensureValueColumnAndBackfill(db); err != nil {
		return fmt.Errorf("migrate value column: %w", err)
	}
	return nil
}

func ensureValueColumnAndBackfill(db *sql.DB) error {
	rows, err := db.Query(`PRAGMA table_info(components)`)
	if err != nil {
		return err
	}
	hasValue := false
	for rows.Next() {
		var (
			cid       int
			name      string
			colType   string
			notNull   int
			dfltValue sql.NullString
			pk        int
		)
		if err := rows.Scan(&cid, &name, &colType, &notNull, &dfltValue, &pk); err != nil {
			_ = rows.Close()
			return err
		}
		if strings.EqualFold(name, "value") {
			hasValue = true
		}
	}
	if err := rows.Close(); err != nil {
		return err
	}

	if !hasValue {
		if _, err := db.Exec(`ALTER TABLE components ADD COLUMN value TEXT NOT NULL DEFAULT ''`); err != nil {
			return err
		}
	}

	// Backfill missing values for existing passive components (Capacitors, Resistors, Inductors).
	type candidate struct {
		id       int64
		category string
		desc     string
		mfrPN    string
	}
	cRows, err := db.Query(`
		SELECT id, category, description, mfr_part_number
		FROM components
		WHERE value = '' AND category IN ('Capacitors', 'Resistors', 'Inductors')
	`)
	if err != nil {
		return err
	}
	var pending []candidate
	for cRows.Next() {
		var c candidate
		if err := cRows.Scan(&c.id, &c.category, &c.desc, &c.mfrPN); err != nil {
			_ = cRows.Close()
			return err
		}
		pending = append(pending, c)
	}
	if err := cRows.Close(); err != nil {
		return err
	}

	for _, c := range pending {
		extracted := ExtractComponentValue(c.category, c.desc, c.mfrPN, nil)
		if extracted == "" {
			continue
		}
		if _, err := db.Exec(`UPDATE components SET value = ? WHERE id = ?`, extracted, c.id); err != nil {
			return err
		}
	}
	return nil
}

func (s *Store) UpsertComponent(in UpsertComponentInput) (Component, bool, error) {
	source := strings.ToUpper(strings.TrimSpace(in.Source))
	if source == "" {
		source = "MANUAL"
	}

	scannedCode := strings.TrimSpace(in.ScannedCode)
	if scannedCode == "" {
		scannedCode = strings.TrimSpace(in.ManufacturerPartNumber)
	}
	if scannedCode == "" {
		return Component{}, false, errors.New("scannedCode or manufacturerPartNumber is required")
	}

	if in.Quantity < 0 {
		return Component{}, false, errors.New("quantity cannot be negative")
	}

	rawSubcategory := strings.TrimSpace(in.Subcategory)
	rawCategory := strings.TrimSpace(in.Category)
	if rawSubcategory == "" && rawCategory != "" {
		rawSubcategory = rawCategory
	}

	category := rawCategory
	if category == "" {
		category = NormalizeCategory(rawSubcategory, in.Description)
	} else {
		category = NormalizeCategory(category, in.Description)
	}

	value := strings.TrimSpace(in.Value)
	if value == "" {
		value = ExtractComponentValue(category, in.Description, in.ManufacturerPartNumber, nil)
	}

	now := time.Now().UTC().Format(time.RFC3339)

	existing, err := s.findBySourceAndCode(source, scannedCode)
	if err != nil && !errors.Is(err, ErrNotFound) {
		return Component{}, false, err
	}

	if err == nil {
		newQty := existing.Quantity + in.Quantity
		if strings.EqualFold(strings.TrimSpace(in.Mode), "set") {
			newQty = in.Quantity
		}

		mfrPN := pickNonEmpty(in.ManufacturerPartNumber, existing.ManufacturerPartNumber)
		distPN := pickNonEmpty(in.DistributorPartNumber, existing.DistributorPartNumber)
		manufacturer := pickNonEmpty(in.Manufacturer, existing.Manufacturer)
		cat := existing.Category
		if strings.TrimSpace(in.Category) != "" || cat == "" || cat == "Uncategorized" {
			cat = pickNonEmpty(category, existing.Category)
		}
		subcat := pickNonEmpty(rawSubcategory, existing.Subcategory)
		pkg := pickNonEmpty(in.PackageType, existing.PackageType)
		desc := pickNonEmpty(in.Description, existing.Description)
		val := pickNonEmpty(value, existing.Value)
		if val == "" {
			val = ExtractComponentValue(cat, desc, mfrPN, nil)
		}
		datasheet := pickNonEmpty(in.DatasheetURL, existing.DatasheetURL)
		productURL := pickNonEmpty(in.ProductURL, existing.ProductURL)
		location := pickNonEmpty(in.Location, existing.Location)
		notes := pickNonEmpty(in.Notes, existing.Notes)

		_, err = s.db.Exec(`
			UPDATE components
			SET mfr_part_number = ?,
				distributor_part_number = ?,
				manufacturer = ?,
				category = ?,
				subcategory = ?,
				value = ?,
				package_type = ?,
				description = ?,
				datasheet_url = ?,
				product_url = ?,
				quantity = ?,
				location = ?,
				notes = ?,
				updated_at = ?
			WHERE id = ?
		`, mfrPN, distPN, manufacturer, cat, subcat, val, pkg, desc, datasheet, productURL, newQty, location, notes, now, existing.ID)
		if err != nil {
			return Component{}, false, err
		}

		updated, err := s.GetComponent(existing.ID)
		return updated, false, err
	}

	res, err := s.db.Exec(`
		INSERT INTO components (
			source, scanned_code, mfr_part_number, distributor_part_number,
			manufacturer, category, subcategory, value, package_type,
			description, datasheet_url, product_url,
			quantity, location, notes, created_at, updated_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
	`,
		source,
		scannedCode,
		strings.TrimSpace(in.ManufacturerPartNumber),
		strings.TrimSpace(in.DistributorPartNumber),
		strings.TrimSpace(in.Manufacturer),
		category,
		rawSubcategory,
		value,
		strings.TrimSpace(in.PackageType),
		strings.TrimSpace(in.Description),
		strings.TrimSpace(in.DatasheetURL),
		strings.TrimSpace(in.ProductURL),
		in.Quantity,
		strings.TrimSpace(in.Location),
		strings.TrimSpace(in.Notes),
		now,
		now,
	)
	if err != nil {
		return Component{}, false, err
	}

	id, err := res.LastInsertId()
	if err != nil {
		return Component{}, false, err
	}

	created, err := s.GetComponent(id)
	return created, true, err
}

func (s *Store) GetComponent(id int64) (Component, error) {
	row := s.db.QueryRow(`
		SELECT id, source, scanned_code, mfr_part_number, distributor_part_number,
			manufacturer, category, subcategory, value, package_type,
			description, datasheet_url, product_url,
			quantity, location, notes, created_at, updated_at
		FROM components
		WHERE id = ?
	`, id)
	return scanComponent(row)
}

func (s *Store) findBySourceAndCode(source, scannedCode string) (Component, error) {
	row := s.db.QueryRow(`
		SELECT id, source, scanned_code, mfr_part_number, distributor_part_number,
			manufacturer, category, subcategory, value, package_type,
			description, datasheet_url, product_url,
			quantity, location, notes, created_at, updated_at
		FROM components
		WHERE UPPER(source) = UPPER(?) AND UPPER(scanned_code) = UPPER(?)
		LIMIT 1
	`, source, scannedCode)
	return scanComponent(row)
}

func (s *Store) UpdateComponent(id int64, in UpdateComponentInput) (Component, error) {
	existing, err := s.GetComponent(id)
	if err != nil {
		return Component{}, err
	}

	if in.ManufacturerPartNumber != nil {
		existing.ManufacturerPartNumber = strings.TrimSpace(*in.ManufacturerPartNumber)
	}
	if in.DistributorPartNumber != nil {
		existing.DistributorPartNumber = strings.TrimSpace(*in.DistributorPartNumber)
	}
	if in.Manufacturer != nil {
		existing.Manufacturer = strings.TrimSpace(*in.Manufacturer)
	}
	if in.Category != nil {
		cat := strings.TrimSpace(*in.Category)
		if cat == "" {
			cat = "Uncategorized"
		}
		existing.Category = cat
	}
	if in.Subcategory != nil {
		existing.Subcategory = strings.TrimSpace(*in.Subcategory)
	}
	if in.Value != nil {
		existing.Value = strings.TrimSpace(*in.Value)
	}
	if in.PackageType != nil {
		existing.PackageType = strings.TrimSpace(*in.PackageType)
	}
	if in.Description != nil {
		existing.Description = strings.TrimSpace(*in.Description)
	}
	if in.Value == nil && existing.Value == "" && (in.Category != nil || in.Description != nil) {
		existing.Value = ExtractComponentValue(existing.Category, existing.Description, existing.ManufacturerPartNumber, nil)
	}
	if in.DatasheetURL != nil {
		existing.DatasheetURL = strings.TrimSpace(*in.DatasheetURL)
	}
	if in.ProductURL != nil {
		existing.ProductURL = strings.TrimSpace(*in.ProductURL)
	}
	if in.Location != nil {
		existing.Location = strings.TrimSpace(*in.Location)
	}
	if in.Notes != nil {
		existing.Notes = strings.TrimSpace(*in.Notes)
	}
	if in.Quantity != nil {
		if *in.Quantity < 0 {
			return Component{}, errors.New("quantity cannot be negative")
		}
		existing.Quantity = *in.Quantity
	}
	if in.QuantityDelta != nil {
		next := existing.Quantity + *in.QuantityDelta
		if next < 0 {
			next = 0
		}
		existing.Quantity = next
	}

	now := time.Now().UTC().Format(time.RFC3339)

	_, err = s.db.Exec(`
		UPDATE components
		SET mfr_part_number = ?,
			distributor_part_number = ?,
			manufacturer = ?,
			category = ?,
			subcategory = ?,
			value = ?,
			package_type = ?,
			description = ?,
			datasheet_url = ?,
			product_url = ?,
			quantity = ?,
			location = ?,
			notes = ?,
			updated_at = ?
		WHERE id = ?
	`,
		existing.ManufacturerPartNumber,
		existing.DistributorPartNumber,
		existing.Manufacturer,
		existing.Category,
		existing.Subcategory,
		existing.Value,
		existing.PackageType,
		existing.Description,
		existing.DatasheetURL,
		existing.ProductURL,
		existing.Quantity,
		existing.Location,
		existing.Notes,
		now,
		id,
	)
	if err != nil {
		return Component{}, err
	}

	return s.GetComponent(id)
}

func (s *Store) DeleteComponent(id int64) error {
	res, err := s.db.Exec(`DELETE FROM components WHERE id = ?`, id)
	if err != nil {
		return err
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if affected == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *Store) ListComponents(filter ListFilter) ([]Component, error) {
	var where []string
	var args []any

	if cat := strings.TrimSpace(filter.Category); cat != "" {
		where = append(where, "category = ?")
		args = append(args, cat)
	}

	if src := strings.ToUpper(strings.TrimSpace(filter.Source)); src != "" {
		where = append(where, "UPPER(source) = ?")
		args = append(args, src)
	}

	switch strings.ToLower(strings.TrimSpace(filter.InStock)) {
	case "true", "1", "yes":
		where = append(where, "quantity > 0")
	case "zero", "false", "0", "empty":
		where = append(where, "quantity = 0")
	}

	// Multi-token search: every whitespace-separated term must match at least one searchable column.
	for _, term := range strings.Fields(filter.Query) {
		like := "%" + strings.ToLower(term) + "%"
		where = append(where, `(
			LOWER(scanned_code) LIKE ? OR
			LOWER(mfr_part_number) LIKE ? OR
			LOWER(distributor_part_number) LIKE ? OR
			LOWER(manufacturer) LIKE ? OR
			LOWER(category) LIKE ? OR
			LOWER(subcategory) LIKE ? OR
			LOWER(value) LIKE ? OR
			LOWER(package_type) LIKE ? OR
			LOWER(description) LIKE ? OR
			LOWER(location) LIKE ? OR
			LOWER(notes) LIKE ?
		)`)
		for i := 0; i < 11; i++ {
			args = append(args, like)
		}
	}

	orderCol := "updated_at"
	switch filter.Sort {
	case "updated_at", "created_at", "quantity", "category", "manufacturer", "scanned_code", "location", "value":
		orderCol = filter.Sort
	case "part", "mfr_part_number":
		orderCol = "CASE WHEN mfr_part_number <> '' THEN LOWER(mfr_part_number) ELSE LOWER(scanned_code) END"
	}

	orderDir := "DESC"
	if strings.EqualFold(filter.Dir, "asc") {
		orderDir = "ASC"
	}

	query := `
		SELECT id, source, scanned_code, mfr_part_number, distributor_part_number,
			manufacturer, category, subcategory, value, package_type,
			description, datasheet_url, product_url,
			quantity, location, notes, created_at, updated_at
		FROM components
	`
	if len(where) > 0 {
		query += " WHERE " + strings.Join(where, " AND ")
	}
	query += fmt.Sprintf(" ORDER BY %s %s, id DESC", orderCol, orderDir)

	rows, err := s.db.Query(query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	components := make([]Component, 0)
	for rows.Next() {
		c, err := scanComponent(rows)
		if err != nil {
			return nil, err
		}
		components = append(components, c)
	}
	return components, rows.Err()
}

func (s *Store) ListCategories() ([]CategorySummary, error) {
	rows, err := s.db.Query(`
		SELECT category, COUNT(*) AS item_count, COALESCE(SUM(quantity), 0) AS total_units
		FROM components
		GROUP BY category
		ORDER BY LOWER(category) ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	categories := make([]CategorySummary, 0)
	for rows.Next() {
		var cs CategorySummary
		if err := rows.Scan(&cs.Name, &cs.ItemCount, &cs.TotalUnits); err != nil {
			return nil, err
		}
		categories = append(categories, cs)
	}
	return categories, rows.Err()
}

type rowScanner interface {
	Scan(dest ...any) error
}

func scanComponent(r rowScanner) (Component, error) {
	var c Component
	err := r.Scan(
		&c.ID,
		&c.Source,
		&c.ScannedCode,
		&c.ManufacturerPartNumber,
		&c.DistributorPartNumber,
		&c.Manufacturer,
		&c.Category,
		&c.Subcategory,
		&c.Value,
		&c.PackageType,
		&c.Description,
		&c.DatasheetURL,
		&c.ProductURL,
		&c.Quantity,
		&c.Location,
		&c.Notes,
		&c.CreatedAt,
		&c.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Component{}, ErrNotFound
	}
	return c, err
}

func pickNonEmpty(primary, fallback string) string {
	if trimmed := strings.TrimSpace(primary); trimmed != "" {
		return trimmed
	}
	return fallback
}

package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

type LookupResult struct {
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
}

type DistributorClient struct {
	httpClient   *http.Client
	mouserAPIKey string
}

func NewDistributorClient(mouserAPIKey string) *DistributorClient {
	return &DistributorClient{
		httpClient:   &http.Client{Timeout: 10 * time.Second},
		mouserAPIKey: strings.TrimSpace(mouserAPIKey),
	}
}

func (c *DistributorClient) LookupLCSC(ctx context.Context, productCode string) (*LookupResult, error) {
	code := strings.ToUpper(strings.TrimSpace(productCode))
	if code == "" {
		return nil, errors.New("product code is required")
	}

	endpoint := "https://wmsc.lcsc.com/ftps/wm/product/detail?productCode=" + url.QueryEscape(code)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "Mozilla/5.0")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("LCSC HTTP %d", resp.StatusCode)
	}

	var parsed struct {
		Code   int `json:"code"`
		Result *struct {
			ProductCode       string `json:"productCode"`
			ProductModel      string `json:"productModel"`
			Title             string `json:"title"`
			BrandNameEn       string `json:"brandNameEn"`
			CatalogName       string `json:"catalogName"`
			WmCatalogNameEn   string `json:"wmCatalogNameEn"`
			ParentCatalogName string `json:"parentCatalogName"`
			EncapStandard     string `json:"encapStandard"`
			ProductIntroEn    string `json:"productIntroEn"`
			ProductDescEn     string `json:"productDescEn"`
			PdfURL            string `json:"pdfUrl"`
			PdfLinkURL        string `json:"pdfLinkUrl"`
			ParamVOList       []struct {
				ParamNameEn  string `json:"paramNameEn"`
				ParamName    string `json:"paramName"`
				ParamValueEn string `json:"paramValueEn"`
				ParamValue   string `json:"paramValue"`
			} `json:"paramVOList"`
		} `json:"result"`
	}
	if err := json.Unmarshal(body, &parsed); err != nil {
		return nil, err
	}
	if parsed.Code != 200 || parsed.Result == nil {
		return nil, ErrNotFound
	}

	r := parsed.Result
	distCode := firstNonEmpty(r.ProductCode, code)
	rawCat := firstNonEmpty(r.CatalogName, r.WmCatalogNameEn, r.ParentCatalogName)
	desc := firstNonEmpty(r.ProductIntroEn, r.ProductDescEn, r.Title)
	cat := NormalizeCategory(rawCat, desc)
	pkg := strings.TrimSpace(r.EncapStandard)
	if pkg == "-" {
		pkg = ""
	}
	mpn := strings.TrimSpace(r.ProductModel)
	params := make([]ParamPair, 0, len(r.ParamVOList))
	for _, p := range r.ParamVOList {
		params = append(params, ParamPair{
			Name:  firstNonEmpty(p.ParamNameEn, p.ParamName),
			Value: firstNonEmpty(p.ParamValueEn, p.ParamValue),
		})
	}
	val := ExtractComponentValue(cat, desc, mpn, params)

	return &LookupResult{
		Source:                 "LCSC",
		ScannedCode:            code,
		ManufacturerPartNumber: mpn,
		DistributorPartNumber:  distCode,
		Manufacturer:           strings.TrimSpace(r.BrandNameEn),
		Category:               cat,
		Subcategory:            rawCat,
		Value:                  val,
		PackageType:            pkg,
		Description:            desc,
		DatasheetURL:           firstNonEmpty(r.PdfURL, r.PdfLinkURL),
		ProductURL:             "https://www.lcsc.com/product-detail/" + distCode + ".html",
	}, nil
}

func (c *DistributorClient) LookupMouser(ctx context.Context, partNumber string) (*LookupResult, error) {
	part := strings.TrimSpace(partNumber)
	if part == "" {
		return nil, errors.New("part number is required")
	}
	if c.mouserAPIKey == "" {
		return nil, errors.New("mouser API key not configured")
	}

	payload, err := json.Marshal(map[string]any{
		"SearchByPartRequest": map[string]string{
			"mouserPartNumber":  part,
			"partSearchOptions": "",
		},
	})
	if err != nil {
		return nil, err
	}

	endpoint := "https://api.mouser.com/api/v1/search/partnumber?apiKey=" + url.QueryEscape(c.mouserAPIKey)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(payload))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json; charset=UTF-8")
	req.Header.Set("Accept", "application/json")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("Mouser HTTP %d", resp.StatusCode)
	}

	var parsed struct {
		Errors []struct {
			Message string `json:"Message"`
		} `json:"Errors"`
		SearchResults *struct {
			Parts []struct {
				Manufacturer           string `json:"Manufacturer"`
				ManufacturerPartNumber string `json:"ManufacturerPartNumber"`
				MouserPartNumber       string `json:"MouserPartNumber"`
				Category               string `json:"Category"`
				Description            string `json:"Description"`
				DataSheetURL           string `json:"DataSheetUrl"`
				ProductDetailURL       string `json:"ProductDetailUrl"`
				ProductAttributes      []struct {
					AttributeName  string `json:"AttributeName"`
					AttributeValue string `json:"AttributeValue"`
				} `json:"ProductAttributes"`
			} `json:"Parts"`
		} `json:"SearchResults"`
	}
	if err := json.Unmarshal(body, &parsed); err != nil {
		return nil, err
	}
	if len(parsed.Errors) > 0 {
		return nil, errors.New(firstNonEmpty(parsed.Errors[0].Message, "Mouser API error"))
	}
	if parsed.SearchResults == nil || len(parsed.SearchResults.Parts) == 0 {
		return nil, ErrNotFound
	}

	selected := parsed.SearchResults.Parts[0]
	for _, p := range parsed.SearchResults.Parts {
		if strings.EqualFold(strings.TrimSpace(p.ManufacturerPartNumber), part) ||
			strings.EqualFold(strings.TrimSpace(p.MouserPartNumber), part) {
			selected = p
			break
		}
	}

	rawCat := strings.TrimSpace(selected.Category)
	desc := strings.TrimSpace(selected.Description)
	cat := NormalizeCategory(rawCat, desc)
	mpn := strings.TrimSpace(selected.ManufacturerPartNumber)
	params := make([]ParamPair, 0, len(selected.ProductAttributes))
	for _, a := range selected.ProductAttributes {
		params = append(params, ParamPair{
			Name:  a.AttributeName,
			Value: a.AttributeValue,
		})
	}
	val := ExtractComponentValue(cat, desc, mpn, params)

	return &LookupResult{
		Source:                 "MOUSER",
		ScannedCode:            part,
		ManufacturerPartNumber: mpn,
		DistributorPartNumber:  strings.TrimSpace(selected.MouserPartNumber),
		Manufacturer:           strings.TrimSpace(selected.Manufacturer),
		Category:               cat,
		Subcategory:            rawCat,
		Value:                  val,
		PackageType:            "",
		Description:            desc,
		DatasheetURL:           strings.TrimSpace(selected.DataSheetURL),
		ProductURL:             strings.TrimSpace(selected.ProductDetailURL),
	}, nil
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if trimmed := strings.TrimSpace(v); trimmed != "" {
			return trimmed
		}
	}
	return ""
}

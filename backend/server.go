package main

import (
	"embed"
	"encoding/json"
	"errors"
	"io/fs"
	"net/http"
	"strconv"
	"strings"
)

//go:embed web/*
var webFiles embed.FS

type Server struct {
	store  *Store
	lookup *DistributorClient
	mux    *http.ServeMux
}

func NewServer(store *Store, lookup *DistributorClient) *Server {
	s := &Server{
		store:  store,
		lookup: lookup,
		mux:    http.NewServeMux(),
	}
	s.registerRoutes()
	return s
}

func (s *Server) Handler() http.Handler {
	return withCORS(s.mux)
}

func (s *Server) registerRoutes() {
	s.mux.HandleFunc("GET /api/health", s.handleHealth)
	s.mux.HandleFunc("GET /api/components", s.handleListComponents)
	s.mux.HandleFunc("POST /api/components", s.handleUpsertComponent)
	s.mux.HandleFunc("PATCH /api/components/{id}", s.handleUpdateComponent)
	s.mux.HandleFunc("DELETE /api/components/{id}", s.handleDeleteComponent)
	s.mux.HandleFunc("GET /api/categories", s.handleListCategories)
	s.mux.HandleFunc("POST /api/lookup", s.handleLookup)

	webSub, err := fs.Sub(webFiles, "web")
	if err != nil {
		panic(err)
	}
	fileServer := http.FileServer(http.FS(webSub))
	s.mux.Handle("GET /", fileServer)
}

func (s *Server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

func (s *Server) handleListComponents(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	filter := ListFilter{
		Query:    q.Get("q"),
		Category: q.Get("category"),
		Source:   q.Get("source"),
		InStock:  q.Get("inStock"),
		Sort:     q.Get("sort"),
		Dir:      q.Get("dir"),
	}

	components, err := s.store.ListComponents(filter)
	if err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}

	categories, err := s.store.ListCategories()
	if err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}

	totalUnits := 0
	for _, c := range components {
		totalUnits += c.Quantity
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"components": components,
		"categories": categories,
		"totalItems": len(components),
		"totalUnits": totalUnits,
	})
}

func (s *Server) handleUpsertComponent(w http.ResponseWriter, r *http.Request) {
	var in UpsertComponentInput
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&in); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	component, created, err := s.store.UpsertComponent(in)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	writeJSON(w, status, map[string]any{
		"component": component,
		"created":   created,
	})
}

func (s *Server) handleUpdateComponent(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid component id")
		return
	}

	var in UpdateComponentInput
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&in); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	component, err := s.store.UpdateComponent(id, in)
	if errors.Is(err, ErrNotFound) {
		writeError(w, http.StatusNotFound, "component not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{"component": component})
}

func (s *Server) handleDeleteComponent(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid component id")
		return
	}

	err = s.store.DeleteComponent(id)
	if errors.Is(err, ErrNotFound) {
		writeError(w, http.StatusNotFound, "component not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}

	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleListCategories(w http.ResponseWriter, _ *http.Request) {
	categories, err := s.store.ListCategories()
	if err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"categories": categories})
}

func (s *Server) handleLookup(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Source string `json:"source"`
		Code   string `json:"code"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<10)).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	src := strings.ToUpper(strings.TrimSpace(req.Source))
	code := strings.TrimSpace(req.Code)
	if code == "" {
		writeError(w, http.StatusBadRequest, "code is required")
		return
	}

	var (
		res *LookupResult
		err error
	)
	switch src {
	case "LCSC":
		res, err = s.lookup.LookupLCSC(r.Context(), code)
	case "MOUSER":
		res, err = s.lookup.LookupMouser(r.Context(), code)
	default:
		writeError(w, http.StatusBadRequest, "source must be LCSC or MOUSER")
		return
	}

	if errors.Is(err, ErrNotFound) {
		writeError(w, http.StatusNotFound, "component not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{"component": res})
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeError(w http.ResponseWriter, status int, message string) {
	writeJSON(w, status, map[string]string{"error": message})
}

func withCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PATCH, DELETE, OPTIONS")
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

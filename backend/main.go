package main

import (
	"context"
	"errors"
	"flag"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

func main() {
	addr := flag.String("addr", envOrDefault("ADDR", ":8080"), "HTTP listen address (defaults to ADDR env or :8080)")
	dbPath := flag.String("db", envOrDefault("DB_PATH", "storage.db"), "SQLite database path (defaults to DB_PATH env or storage.db)")
	mouserKeyFlag := flag.String("mouser-key", "", "Mouser API key (defaults to MOUSER_API_KEY env or mouser.key file)")
	flag.Parse()

	if err := ensureDBParentDir(*dbPath); err != nil {
		log.Fatalf("failed to create database directory: %v", err)
	}

	store, err := OpenStore(*dbPath)
	if err != nil {
		log.Fatalf("failed to open database: %v", err)
	}
	defer store.Close()

	mouserKey := resolveMouserKey(*mouserKeyFlag)
	client := NewDistributorClient(mouserKey)
	server := NewServer(store, client)

	httpServer := &http.Server{
		Addr:              *addr,
		Handler:           server.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	errCh := make(chan error, 1)
	go func() {
		log.Printf("listening on %s (db=%s)", *addr, *dbPath)
		errCh <- httpServer.ListenAndServe()
	}()

	select {
	case err := <-errCh:
		if err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("server error: %v", err)
		}
	case <-ctx.Done():
		log.Printf("shutting down server...")
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		if err := httpServer.Shutdown(shutdownCtx); err != nil {
			log.Printf("graceful shutdown error: %v", err)
		}
	}
}

func envOrDefault(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func ensureDBParentDir(dbPath string) error {
	trimmed := strings.TrimSpace(dbPath)
	if trimmed == "" || trimmed == ":memory:" || strings.HasPrefix(trimmed, "file:") {
		return nil
	}
	dir := filepath.Dir(trimmed)
	if dir == "." || dir == "" {
		return nil
	}
	return os.MkdirAll(dir, 0o755)
}

func resolveMouserKey(flagVal string) string {
	if v := strings.TrimSpace(flagVal); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("MOUSER_API_KEY")); v != "" {
		return v
	}
	for _, candidate := range []string{"mouser.key", filepath.Join("..", "mouser.key")} {
		if data, err := os.ReadFile(candidate); err == nil {
			if v := strings.TrimSpace(string(data)); v != "" {
				return v
			}
		}
	}
	return "b2f9da89-5c07-449f-9d1b-35b04a254541"
}

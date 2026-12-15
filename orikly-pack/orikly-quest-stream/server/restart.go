package main

// Кнопка «↻» на плитке (0.6.0): перезапустить стрим на очках с ноутбука.
// POST /api/restart?id=<id> → очкам {"type":"restart"} → очки делают полный перезапуск, как после сна:
// новое разрешение на захват, новый кодировщик, новое соединение. Нужны ADB-разрешения на очках
// (PROJECT_MEDIA, SYSTEM_ALERT_WINDOW); очки старее 0.6.0 команду просто игнорируют.

import (
	"log"
	"net/http"
	"time"
)

func handleRestart(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost || !sameOrigin(r) {
		http.Error(w, "forbidden", http.StatusForbidden) // only our own page
		return
	}
	d := devices.get(r.URL.Query().Get("id"), false)
	if d == nil {
		http.Error(w, "unknown headset", http.StatusNotFound)
		return
	}
	d.mu.Lock()
	conn := d.conn
	d.mu.Unlock()
	if conn == nil {
		http.Error(w, "headset offline", http.StatusConflict)
		return
	}
	d.writeMu.Lock()
	conn.SetWriteDeadline(time.Now().Add(5 * time.Second))
	err := conn.WriteJSON(map[string]string{"type": "restart"})
	d.writeMu.Unlock()
	if err != nil {
		http.Error(w, "cannot reach the headset", http.StatusBadGateway)
		return
	}
	log.Printf("restart requested from the page: %s", d.label())
	w.Write([]byte("ok"))
}

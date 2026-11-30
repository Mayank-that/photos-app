// Unforgettable Experiences for Windows.
// Runs a tiny local server on 127.0.0.1:5000 that serves the latest app from GitHub Pages
// and does the jobs a browser can't (Google Photos downloads, uploads without CORS limits),
// then opens the app in its own Edge/Chrome app window. It quits a minute after the window closes.
package main

import (
	"bytes"
	"crypto/rand"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"mime/multipart"
	"net"
	"net/http"
	"net/textproto"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync/atomic"
	"time"
)

//go:embed fallback.html
var fallbackHTML []byte

const (
	addr     = "127.0.0.1:5000"
	appURL   = "http://localhost:5000/"
	liveHTML = "https://mayank-that.github.io/photos-app/index.html"
)

var (
	token    string
	lastPing atomic.Int64
	client   = &http.Client{Timeout: 10 * time.Minute, CheckRedirect: keepAuth}
)

// keepAuth keeps the Google login header when Google redirects a photo download to another Google host.
func keepAuth(req *http.Request, via []*http.Request) error {
	if len(via) >= 10 {
		return fmt.Errorf("too many redirects")
	}
	h := req.URL.Hostname()
	if a := via[0].Header.Get("Authorization"); a != "" && (strings.HasSuffix(h, "googleusercontent.com") || strings.HasSuffix(h, "google.com") || strings.HasSuffix(h, "googleapis.com")) {
		req.Header.Set("Authorization", a)
	}
	return nil
}

func cacheFile() string {
	dir, err := os.UserConfigDir()
	if err != nil {
		dir = os.TempDir()
	}
	dir = filepath.Join(dir, "UnforgettableExperiences")
	os.MkdirAll(dir, 0o755)
	return filepath.Join(dir, "index.html")
}

// latestHTML gets the newest app from GitHub Pages, falling back to the last copy, then to the built-in one.
func latestHTML() []byte {
	c := &http.Client{Timeout: 6 * time.Second}
	r, err := c.Get(fmt.Sprintf("%s?t=%d", liveHTML, time.Now().UnixNano()))
	if err == nil {
		defer r.Body.Close()
		b, err := io.ReadAll(r.Body)
		if err == nil && r.StatusCode == 200 && bytes.Contains(b, []byte("<html")) && len(b) > 1000 {
			os.WriteFile(cacheFile(), b, 0o644)
			return b
		}
	}
	if b, err := os.ReadFile(cacheFile()); err == nil && len(b) > 1000 {
		return b
	}
	return fallbackHTML
}

// shim gives the web app the same "Native" helper it has on the phone.
func shim() string {
	return `<script>
(function(){
  const T = ` + fmt.Sprintf("%q", token) + `;
  const call = (path, body) => fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-UE-Token': T }, body: JSON.stringify(body) })
    .then(r => r.json()).catch(e => ({ status: 0, body: String(e) }));
  const reply = (id, r) => window.__native && window.__native(id, r.status, r.body);
  let popup = null;
  window.Native = {
    platform: () => 'desktop',
    version: () => '99',
    http: (id, method, url, headers, body) => { call('/api/http', { method, url, headers: JSON.parse(headers || '{}'), body }).then(r => reply(id, r)); },
    transfer: (id, src, srcHeaders, dest, fields, filename, mime) => { call('/api/transfer', { src, srcHeaders: JSON.parse(srcHeaders || '{}'), dest, fields: JSON.parse(fields || '{}'), filename, mime }).then(r => reply(id, r)); },
    openUrl: (u) => { window.open(u, '_blank'); },
    openInApp: (u) => { popup = window.open(u, 'ue_google', 'width=1100,height=780'); },
    closeSheet: () => { try { popup && popup.close(); } catch (e) {} window.focus(); },
    bringToFront: () => window.focus(),
    toast: (m) => {},
  };
  setInterval(() => fetch('/api/ping', { method: 'POST', headers: { 'X-UE-Token': T } }).catch(() => {}), 10000);
})();
</script>`
}

func serveApp(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" && r.URL.Path != "/index.html" {
		http.NotFound(w, r)
		return
	}
	html := latestHTML()
	i := bytes.Index(html, []byte("<head>"))
	out := html
	if i >= 0 {
		i += len("<head>")
		out = append(append(append([]byte{}, html[:i]...), []byte(shim())...), html[i:]...)
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.Write(out)
}

func authorized(r *http.Request) bool {
	return r.Method == "POST" && r.Header.Get("X-UE-Token") == token
}

type result struct {
	Status int    `json:"status"`
	Body   string `json:"body"`
}

func writeJSON(w http.ResponseWriter, v result) {
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(v)
}

func apiHTTP(w http.ResponseWriter, r *http.Request) {
	if !authorized(r) {
		http.Error(w, "forbidden", 403)
		return
	}
	var q struct {
		Method  string            `json:"method"`
		URL     string            `json:"url"`
		Headers map[string]string `json:"headers"`
		Body    string            `json:"body"`
	}
	json.NewDecoder(r.Body).Decode(&q)
	var body io.Reader
	if q.Body != "" && q.Method != "GET" {
		body = strings.NewReader(q.Body)
	}
	req, err := http.NewRequest(q.Method, q.URL, body)
	if err != nil {
		writeJSON(w, result{0, err.Error()})
		return
	}
	for k, v := range q.Headers {
		req.Header.Set(k, v)
	}
	resp, err := client.Do(req)
	if err != nil {
		writeJSON(w, result{0, err.Error()})
		return
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	writeJSON(w, result{resp.StatusCode, string(b)})
}

func apiTransfer(w http.ResponseWriter, r *http.Request) {
	if !authorized(r) {
		http.Error(w, "forbidden", 403)
		return
	}
	var q struct {
		Src        string            `json:"src"`
		SrcHeaders map[string]string `json:"srcHeaders"`
		Dest       string            `json:"dest"`
		Fields     map[string]string `json:"fields"`
		Filename   string            `json:"filename"`
		Mime       string            `json:"mime"`
	}
	json.NewDecoder(r.Body).Decode(&q)

	tmp, err := os.CreateTemp("", "ue_media_*.bin")
	if err != nil {
		writeJSON(w, result{0, "DOWNLOAD error: " + err.Error()})
		return
	}
	defer os.Remove(tmp.Name())
	defer tmp.Close()

	req, _ := http.NewRequest("GET", q.Src, nil)
	for k, v := range q.SrcHeaders {
		req.Header.Set(k, v)
	}
	resp, err := client.Do(req)
	if err != nil {
		writeJSON(w, result{0, "DOWNLOAD error: " + err.Error()})
		return
	}
	if resp.StatusCode >= 400 {
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 400))
		resp.Body.Close()
		writeJSON(w, result{-resp.StatusCode, fmt.Sprintf("DOWNLOAD %d: %s", resp.StatusCode, b)})
		return
	}
	ctype := resp.Header.Get("Content-Type")
	n, err := io.Copy(tmp, resp.Body)
	resp.Body.Close()
	if err != nil || n == 0 {
		writeJSON(w, result{-1, "DOWNLOAD empty file"})
		return
	}
	tmp.Seek(0, 0)

	pr, pw := io.Pipe()
	mw := multipart.NewWriter(pw)
	go func() {
		for k, v := range q.Fields {
			mw.WriteField(k, v)
		}
		name := q.Filename
		if name == "" {
			name = "file"
		}
		mt := q.Mime
		if mt == "" {
			mt = ctype
		}
		if mt == "" {
			mt = "application/octet-stream"
		}
		h := make(textproto.MIMEHeader)
		h.Set("Content-Disposition", fmt.Sprintf(`form-data; name="file"; filename=%q`, name))
		h.Set("Content-Type", mt)
		part, err := mw.CreatePart(h)
		if err == nil {
			_, err = io.Copy(part, tmp)
		}
		if err == nil {
			err = mw.Close()
		}
		pw.CloseWithError(err)
	}()
	up, _ := http.NewRequest("POST", q.Dest, pr)
	up.Header.Set("Content-Type", mw.FormDataContentType())
	uresp, err := client.Do(up)
	if err != nil {
		writeJSON(w, result{0, "UPLOAD error: " + err.Error()})
		return
	}
	defer uresp.Body.Close()
	b, _ := io.ReadAll(uresp.Body)
	if uresp.StatusCode >= 400 {
		writeJSON(w, result{uresp.StatusCode, fmt.Sprintf("UPLOAD %d: %s", uresp.StatusCode, b)})
		return
	}
	writeJSON(w, result{uresp.StatusCode, string(b)})
}

// openWindow opens the app in its own window (Edge or Chrome "app" mode), or the default browser.
func openWindow() {
	if runtime.GOOS != "windows" {
		exec.Command("xdg-open", appURL).Start()
		return
	}
	pf := os.Getenv("ProgramFiles")
	pf86 := os.Getenv("ProgramFiles(x86)")
	la := os.Getenv("LocalAppData")
	candidates := []string{
		filepath.Join(pf86, `Microsoft\Edge\Application\msedge.exe`),
		filepath.Join(pf, `Microsoft\Edge\Application\msedge.exe`),
		filepath.Join(pf, `Google\Chrome\Application\chrome.exe`),
		filepath.Join(pf86, `Google\Chrome\Application\chrome.exe`),
		filepath.Join(la, `Google\Chrome\Application\chrome.exe`),
	}
	for _, c := range candidates {
		if _, err := os.Stat(c); err == nil {
			if exec.Command(c, "--app="+appURL, "--window-size=1200,860").Start() == nil {
				return
			}
		}
	}
	exec.Command("rundll32", "url.dll,FileProtocolHandler", appURL).Start()
}

func main() {
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		// Already running: just open another window.
		openWindow()
		return
	}
	b := make([]byte, 16)
	rand.Read(b)
	token = hex.EncodeToString(b)
	lastPing.Store(time.Now().Unix())

	mux := http.NewServeMux()
	mux.HandleFunc("/", serveApp)
	mux.HandleFunc("/api/http", apiHTTP)
	mux.HandleFunc("/api/transfer", apiTransfer)
	mux.HandleFunc("/api/ping", func(w http.ResponseWriter, r *http.Request) {
		if authorized(r) {
			lastPing.Store(time.Now().Unix())
		}
		w.WriteHeader(204)
	})
	go http.Serve(ln, mux)
	openWindow()

	// Quit about a minute after the last app window closes.
	for {
		time.Sleep(15 * time.Second)
		if time.Now().Unix()-lastPing.Load() > 60 {
			os.Exit(0)
		}
	}
}

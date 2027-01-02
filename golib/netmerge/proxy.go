package netmerge

import (
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"strconv"
	"sync"
)

// A web proxy for a laptop on USB tethering. Android sends tethered traffic around VPN apps, but
// connections made to this proxy are re-dialed by the engine, so they use every network.

var (
	proxySrv  *http.Server
	proxyLn   *tetherListener
	proxyAddr string
)

// SetProxy serves the proxy on addr ("192.168.42.129:8282"), or stops it when addr is "".
// Calling it again with the same address does nothing. Pass only the tethering address: the
// proxy has no password, and only clients in that address's /24 are served.
func SetProxy(addr string) error {
	mu.Lock()
	defer mu.Unlock()
	if addr == proxyAddr {
		return nil
	}
	if proxySrv != nil {
		proxySrv.Close()
		proxyLn.closeConns() // Close leaves hijacked (HTTPS) connections open
		proxySrv, proxyLn, proxyAddr = nil, nil, ""
	}
	if addr == "" {
		return nil
	}
	ln, err := net.Listen("tcp4", addr)
	if err != nil {
		return err
	}
	proxyLn = &tetherListener{Listener: ln, conns: map[*tetherConn]struct{}{}}
	proxySrv, proxyAddr = &http.Server{Handler: proxyHandler()}, addr
	go proxySrv.Serve(proxyLn)
	return nil
}

// tetherListener accepts only clients on the tethering subnet and remembers their connections.
type tetherListener struct {
	net.Listener
	mu    sync.Mutex
	conns map[*tetherConn]struct{}
}

func sameSubnet(a, b net.Addr) bool {
	x, ok1 := a.(*net.TCPAddr)
	y, ok2 := b.(*net.TCPAddr)
	mask := net.CIDRMask(24, 32)
	return ok1 && ok2 && x.IP.To4() != nil && x.IP.To4().Mask(mask).Equal(y.IP.To4().Mask(mask))
}

func (l *tetherListener) Accept() (net.Conn, error) {
	for {
		c, err := l.Listener.Accept()
		if err != nil {
			return nil, err
		}
		if !sameSubnet(c.LocalAddr(), c.RemoteAddr()) {
			c.Close()
			continue
		}
		t := &tetherConn{Conn: c, l: l}
		l.mu.Lock()
		l.conns[t] = struct{}{}
		l.mu.Unlock()
		return t, nil
	}
}

func (l *tetherListener) closeConns() {
	l.mu.Lock()
	open := l.conns
	l.conns = map[*tetherConn]struct{}{}
	l.mu.Unlock()
	for c := range open {
		c.Conn.Close()
	}
}

type tetherConn struct {
	net.Conn
	l *tetherListener
}

func (c *tetherConn) Close() error {
	c.l.mu.Lock()
	delete(c.l.conns, c)
	c.l.mu.Unlock()
	return c.Conn.Close()
}

func (c *tetherConn) CloseWrite() error {
	if cw, ok := c.Conn.(interface{ CloseWrite() error }); ok {
		return cw.CloseWrite()
	}
	return c.Conn.Close()
}

// allowTarget keeps proxy clients away from services that are meant to be local to the phone.
var allowTarget = func(ip net.IP) bool {
	return !ip.IsLoopback() && !ip.IsUnspecified() && !ip.IsLinkLocalUnicast()
}

// dialMerged connects through the engine. The connection is counted and limited like any other
// flow, and is closed if its network goes away.
func dialMerged(ctx context.Context, _, address string) (net.Conn, error) {
	host, p, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	port, err := strconv.Atoi(p)
	if err != nil {
		return nil, err
	}
	c, err := bal.DialPinned(ctx, host, port)
	if err != nil {
		return nil, err
	}
	if a, ok := c.RemoteAddr().(*net.TCPAddr); ok && !allowTarget(a.IP) {
		c.Close()
		return nil, errors.New("target not allowed")
	}
	// Hide the *net.TCPConn methods that would move bytes past the engine's counters.
	return counted{c}, nil
}

type counted struct{ net.Conn }

func (c counted) CloseWrite() error {
	if cw, ok := c.Conn.(interface{ CloseWrite() error }); ok {
		return cw.CloseWrite()
	}
	return c.Conn.Close()
}

func proxyHandler() http.Handler {
	plain := &http.Transport{DialContext: dialMerged, DisableKeepAlives: true}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodConnect { // HTTPS: pass the bytes through
			tunnelHTTPS(w, r)
			return
		}
		if r.URL.Host == "" {
			http.Error(w, "this is a proxy", http.StatusBadRequest)
			return
		}
		out := r.Clone(r.Context())
		out.RequestURI = ""
		out.Header.Del("Proxy-Connection")
		resp, err := plain.RoundTrip(out)
		if err != nil {
			http.Error(w, err.Error(), http.StatusBadGateway)
			return
		}
		defer resp.Body.Close()
		for k, v := range resp.Header {
			w.Header()[k] = v
		}
		w.WriteHeader(resp.StatusCode)
		io.Copy(w, resp.Body)
	})
}

func tunnelHTTPS(w http.ResponseWriter, r *http.Request) {
	hj, ok := w.(http.Hijacker)
	if !ok {
		http.Error(w, "cannot tunnel", http.StatusInternalServerError)
		return
	}
	up, err := dialMerged(r.Context(), "tcp", r.Host)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadGateway)
		return
	}
	defer up.Close()
	c, rw, err := hj.Hijack()
	if err != nil {
		return
	}
	defer c.Close()
	io.WriteString(c, "HTTP/1.1 200 Connection established\r\n\r\n")

	// One direction ending cleanly half-closes the other side; an error ends both.
	pipe := func(dst net.Conn, src io.Reader) {
		_, err := io.Copy(struct{ io.Writer }{dst}, src)
		if cw, ok := dst.(interface{ CloseWrite() error }); ok && err == nil {
			cw.CloseWrite()
			return
		}
		up.Close()
		c.Close()
	}
	done := make(chan struct{})
	go func() {
		pipe(up, rw.Reader) // rw holds what was read after the CONNECT line
		close(done)
	}()
	pipe(c, up)
	<-done
}

package netmerge

import (
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
)

func TestProxy(t *testing.T) {
	if err := SetNetworks(`[{"name":"Wi-Fi","handle":"1","v4":true}]`); err != nil {
		t.Fatal(err)
	}
	hello := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, "hello") })
	plain, secure := httptest.NewServer(hello), httptest.NewTLSServer(hello)
	defer plain.Close()
	defer secure.Close()

	proxy := httptest.NewServer(proxyHandler())
	defer proxy.Close()
	u, _ := url.Parse(proxy.URL)

	get := func(target *httptest.Server) (int, string, error) {
		tr := target.Client().Transport.(*http.Transport).Clone()
		tr.Proxy = http.ProxyURL(u)
		defer tr.CloseIdleConnections()
		resp, err := (&http.Client{Transport: tr}).Get(target.URL)
		if err != nil {
			return 0, "", err
		}
		defer resp.Body.Close()
		body, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, string(body), nil
	}

	// The test servers are on loopback, which the proxy refuses.
	if code, _, err := get(plain); err != nil || code != http.StatusBadGateway {
		t.Fatalf("loopback target: code %d, err %v", code, err)
	}
	defer func(old func(net.IP) bool) { allowTarget = old }(allowTarget)
	allowTarget = func(net.IP) bool { return true }

	for _, target := range []*httptest.Server{plain, secure} {
		if _, body, err := get(target); err != nil || body != "hello" {
			t.Fatalf("%s: got %q, %v", target.URL, body, err)
		}
	}
}

func TestProxyServesOnlyItsSubnet(t *testing.T) {
	a := func(ip string) net.Addr { return &net.TCPAddr{IP: net.ParseIP(ip)} }
	if !sameSubnet(a("192.168.42.129"), a("192.168.42.7")) || sameSubnet(a("192.168.42.129"), a("192.168.1.7")) {
		t.Fatal("wrong subnet check")
	}
}

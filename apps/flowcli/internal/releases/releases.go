// Package releases downloads the files of a Flowark release (the API jar, the web app, the agent's wheel and its pinned
// requirements) from GitHub or a mirror folder, and uses a file only when its SHA-256 is the one in the release's SHA256SUMS.
package releases

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

// DefaultRepo is where the releases are published.
const DefaultRepo = "tatharoy/flowark"

const (
	sumsName    = "SHA256SUMS"
	maxFile     = 1 << 30
	maxMetadata = 4 << 20
)

// JarName, WebName and RequirementsName are the file names release.yml gives.
func JarName(v string) string          { return "flowark-api-" + v + ".jar" }
func WebName(v string) string          { return "flowark-web-" + v + ".tar.gz" }
func RequirementsName(v string) string { return "flowark-agent-" + v + "-requirements.txt" }

// The wheel's name holds the version as Python writes it (1.0.0-rc.1 is 1.0.0rc1), so it is found by its pattern.
var wheelName = regexp.MustCompile(`^flowark_agent-[0-9A-Za-z.]+-py3-none-any\.whl$`)

var released = regexp.MustCompile(`^\d+\.\d+\.\d+(-(alpha|beta|rc|main)(\.?\d+)?)?$`)

// IsRelease reports whether v is a version the release pipeline publishes (a local build says "dev" or "0.1.0-dev").
func IsRelease(v string) bool { return released.MatchString(v) }

var versionLike = regexp.MustCompile(`^\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?$`)

// ValidVersion reports whether v can name a release (and, so, a folder).
func ValidVersion(v string) bool { return versionLike.MatchString(v) }

// Files are the downloaded files of a release; Wheel and Requirements are empty without the agent.
type Files struct{ Jar, Web, Wheel, Requirements string }

// Source is where releases come from. With BaseURL, a folder that holds the files and SHA256SUMS; else GitHub, through its
// API when a token is given (a private repository).
type Source struct {
	Repo    string
	BaseURL string
	Token   string // only ever sent to the API's own host
	WebURL  string // https://github.com
	APIURL  string // https://api.github.com
	Out     io.Writer
}

func (s *Source) repo() string {
	if s.Repo == "" {
		return DefaultRepo
	}
	return s.Repo
}

func or(v, fallback string) string {
	if v == "" {
		v = fallback
	}
	return strings.TrimRight(v, "/")
}

func (s *Source) web() string { return or(s.WebURL, "https://github.com") }
func (s *Source) api() string { return or(s.APIURL, "https://api.github.com") }

// Where says in words where the files come from, without any login an address may hold.
func (s *Source) Where() string {
	if s.BaseURL == "" {
		return s.web() + "/" + s.repo() + "/releases"
	}
	if u, err := url.Parse(s.BaseURL); err == nil {
		return u.Redacted()
	}
	return "the folder in FLOWCLI_BASE_URL"
}

// client never lets the Authorization header follow a redirect to another host (GitHub sends downloads to its storage).
func client() *http.Client {
	return &http.Client{
		Timeout: 30 * time.Minute,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) >= 10 {
				return errors.New("too many redirects")
			}
			if req.URL.Host != via[0].URL.Host || req.URL.Scheme != via[0].URL.Scheme {
				req.Header.Del("Authorization")
			}
			return nil
		},
	}
}

func (s *Source) notFound(what string) error {
	switch {
	case s.BaseURL != "":
		return fmt.Errorf("%s was not found in %s (FLOWCLI_BASE_URL): check the folder and the version", what, s.Where())
	case s.Token == "":
		return fmt.Errorf("GitHub answered 404 (not found) for %s of %s. While the repository or its releases are private, set GITHUB_TOKEN "+
			"(or GH_TOKEN) in your environment to a token that can read it, or set FLOWCLI_BASE_URL to a folder that holds the release files. "+
			"Also check that this version was released", what, s.repo())
	}
	return fmt.Errorf("GitHub answered 404 (not found) for %s of %s. The token may not be allowed to read the repository or has expired, "+
		"or this version was not released", what, s.repo())
}

// get asks for an address; accept is for the API. The token goes only to the API's host.
func (s *Source) get(address, accept, what string) (io.ReadCloser, error) {
	req, err := http.NewRequest(http.MethodGet, address, nil)
	if err != nil {
		return nil, fmt.Errorf("%s: the address is not valid", what)
	}
	if accept != "" {
		req.Header.Set("Accept", accept)
	}
	if s.Token != "" && s.BaseURL == "" {
		if api, err := url.Parse(s.api()); err == nil && api.Host == req.URL.Host && api.Scheme == req.URL.Scheme {
			req.Header.Set("Authorization", "Bearer "+s.Token)
		}
	}
	resp, err := client().Do(req)
	if err != nil {
		var u *url.Error
		if errors.As(err, &u) {
			err = u.Err // without the address: a redirect's address holds a signature
		}
		return nil, fmt.Errorf("could not download %s from %s: %w", what, s.Where(), err)
	}
	if resp.StatusCode == http.StatusOK {
		return resp.Body, nil
	}
	resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound {
		return nil, s.notFound(what)
	}
	return nil, fmt.Errorf("could not download %s from %s: it answered %d", what, s.Where(), resp.StatusCode)
}

type apiRelease struct {
	Tag    string `json:"tag_name"`
	Assets []struct {
		Name string `json:"name"`
		URL  string `json:"url"`
	} `json:"assets"`
}

func (s *Source) apiRelease(path, what string) (apiRelease, error) {
	var r apiRelease
	body, err := s.get(s.api()+"/repos/"+s.repo()+"/releases/"+path, "application/vnd.github+json", what)
	if err != nil {
		return r, err
	}
	defer body.Close()
	if err := json.NewDecoder(io.LimitReader(body, maxMetadata)).Decode(&r); err != nil {
		return r, fmt.Errorf("GitHub's answer for %s could not be read: %w", what, err)
	}
	return r, nil
}

// Latest is the version of the latest stable release.
func (s *Source) Latest() (string, error) {
	const what = "the latest release"
	if s.BaseURL != "" {
		return "", fmt.Errorf("a download folder (FLOWCLI_BASE_URL) needs the version: set FLOWCLI_VERSION, or give it in setup")
	}
	tag := ""
	if s.Token != "" {
		r, err := s.apiRelease("latest", what)
		if err != nil {
			return "", err
		}
		tag = r.Tag
	} else {
		// without the API (and its rate limits): /releases/latest redirects to the tag
		c := client()
		c.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
		resp, err := c.Get(s.web() + "/" + s.repo() + "/releases/latest")
		if err != nil {
			return "", fmt.Errorf("could not ask %s for %s: %w", s.Where(), what, err)
		}
		resp.Body.Close()
		if _, after, ok := strings.Cut(resp.Header.Get("Location"), "/releases/tag/"); ok {
			tag = after
		} else {
			return "", s.notFound(what)
		}
	}
	v := strings.TrimPrefix(tag, "v")
	if !ValidVersion(v) {
		return "", fmt.Errorf("the latest release is tagged %q, which is not a version", tag)
	}
	return v, nil
}

// opener gives a way to read a file of the release by name.
func (s *Source) opener(version string) (func(name string) (io.ReadCloser, error), error) {
	if s.BaseURL != "" {
		return func(name string) (io.ReadCloser, error) {
			return s.get(strings.TrimRight(s.BaseURL, "/")+"/"+name, "", name)
		}, nil
	}
	if s.Token == "" {
		return func(name string) (io.ReadCloser, error) {
			return s.get(s.web()+"/"+s.repo()+"/releases/download/v"+version+"/"+name, "", name)
		}, nil
	}
	r, err := s.apiRelease("tags/v"+version, "release v"+version)
	if err != nil {
		return nil, err
	}
	return func(name string) (io.ReadCloser, error) {
		for _, a := range r.Assets {
			if a.Name == name {
				return s.get(a.URL, "application/octet-stream", name)
			}
		}
		return nil, fmt.Errorf("release v%s has no file named %s", version, name)
	}, nil
}

// parseSums reads "hash  name" and "hash *name" lines.
func parseSums(data []byte) map[string]string {
	out := map[string]string{}
	for _, line := range strings.Split(string(data), "\n") {
		f := strings.Fields(line)
		if len(f) == 2 && len(f[0]) == 64 {
			out[strings.TrimPrefix(f[1], "*")] = strings.ToLower(f[0])
		}
	}
	return out
}

// wanted picks the names to download from the list of the release; every one must be listed.
func wanted(sums map[string]string, version string, ai bool) (Files, error) {
	f := Files{Jar: JarName(version), Web: WebName(version)}
	names := []string{f.Jar, f.Web}
	if ai {
		var wheels []string
		for n := range sums {
			if wheelName.MatchString(n) {
				wheels = append(wheels, n)
			}
		}
		if len(wheels) != 1 {
			return f, fmt.Errorf("%s of release %s has no single agent wheel (flowark_agent-*.whl)", sumsName, version)
		}
		f.Wheel, f.Requirements = wheels[0], RequirementsName(version)
		names = append(names, f.Requirements)
	}
	for _, n := range names {
		if sums[n] == "" {
			return f, fmt.Errorf("%s of release %s has no %s: it is not used", sumsName, version, n)
		}
	}
	return f, nil
}

func (f Files) names() []string {
	out := []string{f.Jar, f.Web}
	if f.Wheel != "" {
		out = append(out, f.Wheel, f.Requirements)
	}
	return out
}

func (f Files) in(dir string) Files {
	join := func(n string) string {
		if n == "" {
			return ""
		}
		return filepath.Join(dir, n)
	}
	return Files{Jar: join(f.Jar), Web: join(f.Web), Wheel: join(f.Wheel), Requirements: join(f.Requirements)}
}

// Present gives the files of an earlier download, when all of them are there. It reads nothing but the folder.
func Present(dir, version string, ai bool) (Files, bool) {
	data, err := os.ReadFile(filepath.Join(dir, sumsName))
	if err != nil {
		return Files{}, false
	}
	f, err := wanted(parseSums(data), version, ai)
	if err != nil {
		return Files{}, false
	}
	for _, n := range f.names() {
		if _, err := os.Stat(filepath.Join(dir, n)); err != nil {
			return Files{}, false
		}
	}
	return f.in(dir), true
}

func fileSum(path string) string {
	f, err := os.Open(path)
	if err != nil {
		return ""
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return ""
	}
	return hex.EncodeToString(h.Sum(nil))
}

func verified(dir, version string, ai bool) (Files, bool) {
	f, ok := Present(dir, version, ai)
	if !ok {
		return f, false
	}
	data, err := os.ReadFile(filepath.Join(dir, sumsName))
	if err != nil {
		return f, false
	}
	sums := parseSums(data)
	for _, path := range []string{f.Jar, f.Web, f.Wheel, f.Requirements} {
		if path != "" && fileSum(path) != sums[filepath.Base(path)] {
			return f, false
		}
	}
	return f, true
}

// Download puts the files of a release into dir. Files that are there and match are kept; when all are, nothing is asked of
// the network.
func (s *Source) Download(version, dir string, ai bool) (Files, error) {
	if !ValidVersion(version) {
		return Files{}, fmt.Errorf("%q is not a version like 1.2.3", version)
	}
	if f, ok := verified(dir, version, ai); ok {
		return f, nil
	}
	open, err := s.opener(version)
	if err != nil {
		return Files{}, err
	}
	body, err := open(sumsName)
	if err != nil {
		return Files{}, err
	}
	data, err := io.ReadAll(io.LimitReader(body, maxMetadata))
	body.Close()
	if err != nil {
		return Files{}, fmt.Errorf("could not download %s: %w", sumsName, err)
	}
	sums := parseSums(data)
	f, err := wanted(sums, version, ai)
	if err != nil {
		return Files{}, err
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return Files{}, err
	}
	for _, name := range f.names() {
		if fileSum(filepath.Join(dir, name)) == sums[name] {
			continue
		}
		if s.Out != nil {
			fmt.Fprintf(s.Out, "Downloading %s...\n", name)
		}
		if err := fetch(open, name, filepath.Join(dir, name), sums[name]); err != nil {
			return Files{}, err
		}
	}
	if err := os.WriteFile(filepath.Join(dir, sumsName), data, 0o600); err != nil {
		return Files{}, err
	}
	return f.in(dir), nil
}

// fetch downloads to a temporary file next to dest and moves it there only when its checksum is the expected one.
func fetch(open func(string) (io.ReadCloser, error), name, dest, want string) error {
	body, err := open(name)
	if err != nil {
		return err
	}
	defer body.Close()
	tmp, err := os.CreateTemp(filepath.Dir(dest), name+".part*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	h := sha256.New()
	_, err = io.Copy(io.MultiWriter(tmp, h), io.LimitReader(body, maxFile))
	if cerr := tmp.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return fmt.Errorf("could not download %s: %w", name, err)
	}
	if got := hex.EncodeToString(h.Sum(nil)); got != want {
		return fmt.Errorf("the checksum of %s is %s, but %s says %s: it is not used", name, got, sumsName, want)
	}
	return os.Rename(tmp.Name(), dest)
}

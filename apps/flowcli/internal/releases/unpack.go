package releases

import (
	"archive/tar"
	"compress/gzip"
	"fmt"
	"io"
	"os"
	"path"
	"path/filepath"
)

// Unpack replaces dest with the files of a .tar.gz. Only folders and ordinary files inside dest are accepted: an entry with an
// absolute path, "..", or a link is refused, and then nothing is left of the unpacking.
func Unpack(archive, dest string) (err error) {
	f, err := os.Open(archive)
	if err != nil {
		return err
	}
	defer f.Close()
	gz, err := gzip.NewReader(f)
	if err != nil {
		return fmt.Errorf("%s is not a .tar.gz: %w", filepath.Base(archive), err)
	}
	partial := dest + ".partial"
	if err := os.RemoveAll(partial); err != nil {
		return err
	}
	if err := os.MkdirAll(partial, 0o700); err != nil {
		return err
	}
	defer func() { _ = os.RemoveAll(partial) }()
	tr := tar.NewReader(gz)
	left := int64(maxFile)
	for {
		h, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return fmt.Errorf("could not unpack %s: %w", filepath.Base(archive), err)
		}
		name := path.Clean(h.Name)
		if name == "." {
			continue
		}
		if !filepath.IsLocal(filepath.FromSlash(name)) {
			return fmt.Errorf("%s holds the path %q, which leaves its folder: it is not used", filepath.Base(archive), h.Name)
		}
		to := filepath.Join(partial, filepath.FromSlash(name))
		switch h.Typeflag {
		case tar.TypeDir:
			err = os.MkdirAll(to, 0o700)
		case tar.TypeReg:
			if err = os.MkdirAll(filepath.Dir(to), 0o700); err != nil {
				return err
			}
			var out *os.File
			if out, err = os.OpenFile(to, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o600); err != nil {
				return err
			}
			var n int64
			n, err = io.Copy(out, io.LimitReader(tr, left+1))
			if cerr := out.Close(); err == nil {
				err = cerr
			}
			if left -= n; left < 0 {
				return fmt.Errorf("%s is too large", filepath.Base(archive))
			}
		default:
			return fmt.Errorf("%s holds %q, which is not a file or a folder: it is not used", filepath.Base(archive), h.Name)
		}
		if err != nil {
			return err
		}
	}
	if err := os.RemoveAll(dest); err != nil {
		return err
	}
	return os.Rename(partial, dest)
}

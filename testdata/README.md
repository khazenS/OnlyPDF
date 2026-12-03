# Test PDFs

Synthetic, copyright-free PDFs for testing the reader. All files are generated
from scratch by `generate.sh` (requires Ghostscript and LibreOffice; no other
dependencies). Regenerate with:

```sh
./testdata/generate.sh
```

The script is idempotent and uses a temp dir for intermediates. Output bytes are
not bit-identical between runs (creation date / document ID differ), but content
and properties are.

| File | Pages | Page size | Expected properties |
|------|-------|-----------|---------------------|
| `small.pdf` | 3 | A4 portrait (595x842 pt) | Large "Page N" title + 20 body lines; extractable text |
| `large.pdf` | 320 | A4 portrait | "Page N" on every page + 8 body lines; ~160 KB |
| `scanned.pdf` | 2 | A4 portrait | Raster images only (pages 1-2 of `small.pdf` at 100 dpi), **no text layer** |
| `encrypted.pdf` | 2 | A4 portrait | User password **`test123`** (owner password `owner456`), RC4 128-bit; cannot be opened without the password |
| `outline.pdf` | 6 | A4 portrait | Outline: Chapter 1 -> p1, Chapter 2 -> p3 (child: Section 2.1 -> p4), Chapter 3 -> p5; opens with outline panel (`/PageMode /UseOutlines`) |
| `turkish.pdf` | 2 | A4 portrait | Turkish text with `ÇçĞğİıÖöŞşÜü`, embedded Liberation Sans, text extractable/searchable (e.g. search "Iğdır", "Şırnak", "Üsküdar") |
| `landscape.pdf` | 2 | A4 landscape (842x595 pt) | Simple text |
| `mixed_sizes.pdf` | 3 | A4 portrait, A5 portrait (420x595 pt), A4 landscape | One size per page, in that order |
| `links.pdf` | 3 | A4 portrait | Page 1: "Go to page 3" links to page 3, "Visit example.com" links to `https://example.com/` |
| `corrupt.pdf` | - | - | `%PDF-1.7` header, truncated objects, garbage, no xref/trailer; must fail to open |
| `not_a_pdf.pdf` | - | - | Plain text file with a `.pdf` extension; must fail to open |

All generated text PDFs embed their fonts.

## Verification commands

```sh
# Page count
gs -q -dNODISPLAY -dNOSAFER -c "(small.pdf) (r) file runpdfbegin pdfpagecount = quit"
# Encrypted: fails without, works with password
gs -q -dNODISPLAY -dNOSAFER -sPDFPassword=test123 -c "(encrypted.pdf) (r) file runpdfbegin pdfpagecount = quit"
# Text extraction
gs -q -sDEVICE=txtwrite -o - turkish.pdf
```

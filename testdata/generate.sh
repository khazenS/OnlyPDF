#!/bin/sh
# Regenerates all test PDFs in this directory.
# Requirements: Ghostscript (gs), LibreOffice (libreoffice/soffice), POSIX sh.
# All content is generated from scratch here, so it is copyright-free.
set -eu

OUT=$(cd "$(dirname "$0")" && pwd)
TMP=$(mktemp -d "${TMPDIR:-/tmp}/onlypdf-testdata.XXXXXX")
trap 'rm -rf "$TMP"' EXIT INT TERM

GS="gs -q -dBATCH -dNOPAUSE -dSAFER"
PDFWRITE="$GS -sDEVICE=pdfwrite -dCompatibilityLevel=1.7"

LO=$(command -v libreoffice || command -v soffice || true)
[ -n "$LO" ] || { echo "LibreOffice not found" >&2; exit 1; }

# Shared PostScript helpers.
cat > "$TMP/common.ps" <<'PS'
/A4P { << /PageSize [595 842] >> setpagedevice } def
/A4L { << /PageSize [842 595] >> setpagedevice } def
/A5P { << /PageSize [420 595] >> setpagedevice } def
/pw { currentpagedevice /PageSize get 0 get } def
/ph { currentpagedevice /PageSize get 1 get } def
% (title) n  ->  draws a big title and n lines of body text
/body {
  /n exch def /t exch def
  /Helvetica-Bold findfont 64 scalefont setfont
  60 ph 140 sub moveto t show
  /Helvetica findfont 12 scalefont setfont
  0 1 n 1 sub {
    /i exch def
    60 ph 190 sub i 16 mul sub moveto
    (Lorem ipsum test line ) show i 1 add 3 string cvs show
    (. The quick brown fox jumps.) show
  } for
  0.5 setgray 60 40 moveto
  (OnlyPDF test document - page size: ) show
  pw cvi 5 string cvs show (x) show ph cvi 5 string cvs show ( pt) show
  0 setgray
} def
/pagestr { (Page ) exch 4 string cvs dup length 5 add string
  dup 0 (Page ) putinterval exch 1 index exch 5 exch putinterval } def
PS

gen_ps() { # $1 = output pdf, $2 = ps file, extra args after
  out=$1; ps=$2; shift 2
  # Embed all fonts (incl. base-14) so renderers need no font substitution.
  $PDFWRITE "$@" -sOutputFile="$out" -c "<< /NeverEmbed [ ] >> setdistillerparams" -f "$TMP/common.ps" "$ps"
}

# 1. small.pdf - 3 pages A4 portrait
cat > "$TMP/small.ps" <<'PS'
1 1 3 { A4P pagestr 20 body showpage } for
PS
gen_ps "$OUT/small.pdf" "$TMP/small.ps"

# 2. large.pdf - 320 pages
cat > "$TMP/large.ps" <<'PS'
1 1 320 { A4P pagestr 8 body showpage } for
PS
gen_ps "$OUT/large.pdf" "$TMP/large.ps"

# 3. scanned.pdf - first 2 pages of small.pdf rasterised, no text layer
$GS -sDEVICE=pdfimage24 -r100 -dFirstPage=1 -dLastPage=2 \
    -sOutputFile="$OUT/scanned.pdf" "$OUT/small.pdf"

# 4. encrypted.pdf - 2 pages, user password test123
cat > "$TMP/enc.ps" <<'PS'
1 1 2 { A4P pagestr 10 body showpage } for
PS
gen_ps "$OUT/encrypted.pdf" "$TMP/enc.ps" \
    -sUserPassword=test123 -sOwnerPassword=owner456 -dEncryptionR=3 -dKeyLength=128

# 5. outline.pdf - 6 pages with bookmarks
cat > "$TMP/outline.ps" <<'PS'
[ (Chapter 1) (Chapter 1) (Chapter 2) (Section 2.1) (Chapter 3) (Chapter 3) ]
{ A4P 12 body showpage } forall
[ /Title (Chapter 1) /Page 1 /View [/XYZ null null null] /OUT pdfmark
[ /Count 1 /Title (Chapter 2) /Page 3 /View [/XYZ null null null] /OUT pdfmark
[ /Title (Section 2.1) /Page 4 /View [/XYZ null null null] /OUT pdfmark
[ /Title (Chapter 3) /Page 5 /View [/XYZ null null null] /OUT pdfmark
[ /PageMode /UseOutlines /DOCVIEW pdfmark
PS
gen_ps "$OUT/outline.pdf" "$TMP/outline.ps"

# 6. turkish.pdf - 2 pages of Turkish text via LibreOffice (embedded font)
cat > "$TMP/turkish.fodt" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
 xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
 xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
 xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
 office:version="1.3" office:mimetype="application/vnd.oasis.opendocument.text">
 <office:font-face-decls>
  <style:font-face style:name="Liberation Sans" svg:font-family="'Liberation Sans'" xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"/>
 </office:font-face-decls>
 <office:automatic-styles>
  <style:page-layout style:name="pm1">
   <style:page-layout-properties fo:page-width="21cm" fo:page-height="29.7cm" fo:margin="2cm"/>
  </style:page-layout>
  <style:style style:name="H" style:family="paragraph">
   <style:text-properties style:font-name="Liberation Sans" fo:font-size="28pt" fo:font-weight="bold"/>
  </style:style>
  <style:style style:name="HB" style:family="paragraph">
   <style:paragraph-properties fo:break-before="page"/>
   <style:text-properties style:font-name="Liberation Sans" fo:font-size="28pt" fo:font-weight="bold"/>
  </style:style>
  <style:style style:name="P" style:family="paragraph">
   <style:text-properties style:font-name="Liberation Sans" fo:font-size="14pt"/>
  </style:style>
 </office:automatic-styles>
 <office:master-styles>
  <style:master-page style:name="Standard" style:page-layout-name="pm1"/>
 </office:master-styles>
 <office:body><office:text>
  <text:p text:style-name="H">Sayfa 1 — Türkçe Metin</text:p>
  <text:p text:style-name="P">ÇçĞğİıÖöŞşÜü</text:p>
  <text:p text:style-name="P">Şırnak'ta güneşli bir öğleden sonra; Iğdır, Çanakkale, Üsküdar.</text:p>
  <text:p text:style-name="P">Pijamalı hasta yağız şoföre çabucak güvendi.</text:p>
  <text:p text:style-name="P">İstanbul'da ılık bir rüzgâr esiyordu; çocuklar ağaçların gölgesinde oynuyordu.</text:p>
  <text:p text:style-name="HB">Sayfa 2 — Arama Testi</text:p>
  <text:p text:style-name="P">BÜYÜK HARFLER: ÇĞİÖŞÜ IĞDIR ŞIRNAK</text:p>
  <text:p text:style-name="P">küçük harfler: çğıöşü ığdır şırnak</text:p>
  <text:p text:style-name="P">Öğretmen, öğrencilere Çanakkale Savaşı'nı anlattı.</text:p>
  <text:p text:style-name="P">Üsküdar'a gider iken aldı da bir yağmur.</text:p>
 </office:text></office:body>
</office:document>
XML
"$LO" -env:UserInstallation="file://$TMP/lo-profile" --headless \
    --convert-to pdf --outdir "$TMP" "$TMP/turkish.fodt" >/dev/null 2>&1
cp "$TMP/turkish.pdf" "$OUT/turkish.pdf"

# 7. corrupt.pdf and not_a_pdf.pdf
{
  printf '%%PDF-1.7\n%%\342\343\317\323\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Cou'
  i=0
  while [ $i -lt 64 ]; do printf '\377\376\000GARBAGE\001\002#%%&*'; i=$((i+1)); done
} > "$OUT/corrupt.pdf"
printf 'This is a plain text file, not a PDF.\nIt only has a .pdf extension.\n' > "$OUT/not_a_pdf.pdf"

# 8. landscape.pdf and mixed_sizes.pdf
cat > "$TMP/landscape.ps" <<'PS'
1 1 2 { A4L pagestr 10 body showpage } for
PS
gen_ps "$OUT/landscape.pdf" "$TMP/landscape.ps"

cat > "$TMP/mixed.ps" <<'PS'
A4P (Page 1 A4) 10 body showpage
A5P (Page 2 A5) 10 body showpage
A4L (Page 3 A4L) 10 body showpage
PS
gen_ps "$OUT/mixed_sizes.pdf" "$TMP/mixed.ps"

# 9. links.pdf - 3 pages; page 1 has a link to page 3 and a link to a web page
cat > "$TMP/links.ps" <<'PS'
A4P (Links) 2 body
/Helvetica findfont 20 scalefont setfont
60 600 moveto (Go to page 3) show
60 500 moveto (Visit example.com) show
[ /Rect [50 590 260 625] /Border [0 0 0] /Page 3 /View [/XYZ null null null] /Subtype /Link /ANN pdfmark
[ /Rect [50 490 260 525] /Border [0 0 0]
  /Action << /Subtype /URI /URI (https://example.com/) >> /Subtype /Link /ANN pdfmark
showpage
A4P (Page 2) 10 body showpage
A4P (Page 3) 10 body showpage
PS
gen_ps "$OUT/links.pdf" "$TMP/links.ps"

echo "Generated test PDFs in $OUT"

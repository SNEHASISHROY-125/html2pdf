# html2pdf

<p align="center">
	<img src="https://raw.githubusercontent.com/SNEHASISHROY-125/html2pdf/main/assets/html2pdf-banner.svg" alt="html2pdf — fixed-page HTML reports rendered to PDF on Android" width="100%">
</p>

**html2pdf** turns a purpose-built, fixed-page HTML report into a PDF inside an Android app. It loads the HTML in Android **WebView**, renders each declared A4 page to a JPEG image, and assembles those images into a PDF.

> **Important:** the resulting PDF is raster-based. Its pages look like the rendered report, but text is not selectable or searchable.

## How it works

```text
Fixed-page HTML → Android WebView → one JPEG per A4 page → PDF
```

The renderer expects explicitly composed pages, not a long document that relies on browser pagination. Each `.pdf-page` becomes one physical PDF page. It checks the declared page count, A4 dimensions, required header/footer, and `.pdf-content` overflow before rendering.

## Requirements

- An Android application built with Kivy and python-for-android/Buildozer.
- The [Java renderer source](html2pdf/libs/org/snehasys/pdf/HtmlPdfPrinter.java) included in the Android build.
- An HTML report whose structure follows the fixed-page contract below.
- A writable destination path for the generated PDF.

This is an Android/WebView bridge, not a desktop HTML-to-PDF command-line tool. The Java source is included in this repository and [buildozer.spec](buildozer.spec) is configured to add the renderer source to the Android build.

## Quick start

Call `html2pdf(_html, _pdf)` with paths to the source HTML and destination PDF. Conversion runs asynchronously; completion or failure is reported through the events.

```python
from html2pdf.print import (
		html2pdf,
		on_html_convertion_error,
		on_html_convertion_sucess,
		renderer,
)

# These are the values assigned in the Python wrapper. See the raster
# settings note below before treating them as effective Java renderer settings.
renderer.OUTPUT_DPI = 300
renderer.PAGE_JPEG_QUALITY = 95
renderer.MAX_IMAGE_DIMENSION = 3000
renderer.IMAGE_JPEG_QUALITY = 92

# associate origin to get notified
on_html_convertion_sucess.bind(self)
on_html_convertion_error.bind(self)

@on_html_convertion_sucess
def pdf_created(self, path):
		print("PDF created:", path)


@on_html_convertion_error
def pdf_failed(self, error):
		print("PDF conversion failed:", error)


html2pdf(
		"reports/template/report.html",
		"reports/output/report.pdf",
)
```

The function signature is:

```python
html2pdf(_html: str = None, _pdf: str = None) -> None
```

`_html` and `_pdf` are filesystem paths. The success event is intended to provide the generated PDF path; the error event provides a renderer error message. Keep the Android app alive while conversion is in progress.

### Raster settings

The Python wrapper currently assigns the requested values above. However, the Java renderer in this repository currently uses its own hard-coded values: **180 DPI**, **90% page JPEG quality**, **2400 px maximum image dimension**, and **88% image JPEG quality**. The Python assignments are not wired to Java configuration fields, so they should not be relied on to change output. To change the effective values, update the corresponding constants in [HtmlPdfPrinter.java](html2pdf/libs/org/snehasys/pdf/HtmlPdfPrinter.java) or add a Java configuration API and expose it through Pyjnius.

Higher output DPI increases memory use and PDF size. At 300 DPI, an A4 page is approximately 2480 × 3508 pixels before JPEG compression; test large reports on representative devices.

> **Integration caveat:** the current event dispatcher and Java renderer configuration are still implementation details to verify in your app build. If event handlers do not fire as expected, inspect the [event dispatcher](html2pdf/events/_events.py) and adapt or correct the dispatch implementation before depending on callbacks in production.

## HTML report contract

Create a standalone HTML file with an explicit `.pdf-document` wrapper. The `data-page-count` must exactly equal the number of direct `.pdf-page` children. Every page must have a direct header, content area, and footer.

```html
<div class="pdf-document"
		 data-document-type="valuation-report"
		 data-page-count="2"
		 data-paper="A4"
		 data-orientation="portrait">

	<section class="pdf-page" data-page="1">
		<header class="pdf-header">Company, report title and metadata</header>
		<main class="pdf-content">Page one content</main>
		<footer class="pdf-footer">Report ID · Page 1 of 2</footer>
	</section>

	<section class="pdf-page" data-page="2">
		<header class="pdf-header">Same header on every page</header>
		<main class="pdf-content">Page two content</main>
		<footer class="pdf-footer">Report ID · Page 2 of 2</footer>
	</section>

</div>
```

The page containers must be explicitly composed. Do not let content flow between pages or rely on the browser to decide where pages break. Set explicit numbering in each footer; the renderer does not generate report content or pagination labels for you.

### Fixed A4 layout

Use physical units for document layout. The renderer validates each page against A4 portrait dimensions (210 × 297 mm) and rejects overflowing `.pdf-content` regions.

```css
*, *::before, *::after { box-sizing: border-box; }
html, body { margin: 0; padding: 0; }

.pdf-document {
	width: 210mm;
	margin: 0 auto;
}

.pdf-page {
	width: 210mm;
	height: 297mm;
	box-sizing: border-box;
	padding: 12mm 14mm;
	overflow: hidden;
	display: flex;
	flex-direction: column;
	background: #fff;
}

.pdf-header { flex-shrink: 0; height: 20mm; }
.pdf-content { flex: 1; min-height: 0; }
.pdf-footer { flex-shrink: 0; height: 12mm; }

.keep-together { break-inside: avoid; page-break-inside: avoid; }
.new-page { break-before: page; page-break-before: always; }

@media print {
	@page { size: A4 portrait; margin: 0; }
	.pdf-page { margin: 0; break-after: page; page-break-after: always; }
	.pdf-page:last-child { break-after: auto; page-break-after: auto; }
}
```

Keep the header and footer predictable and within the page padding. A practical main-content height is around 241 mm when using a 20 mm header and 12 mm footer. Split long tables or sections across separately declared pages and repeat table headings as needed.

### Android WebView recommendations

- Prefer bundled/local images and system fonts; do not depend on network fonts or remote assets for critical content.
- Give images fixed-size containers and use `object-fit: contain` for logos/signatures or `cover` for photos.
- Use ordinary HTML and CSS; avoid animation, viewport-based sizing, and JavaScript-dependent layout.
- Check every page for content overflow, overlaps, clipped table rows, footer collisions, and oversized images. `overflow: hidden` clips; it does not make content fit.
- Use browser preview styling (for example, a grey page background and subtle shadows) only as presentation. The renderer removes preview framing and renders the fixed A4 page boxes.

## Events

The public event names are `on_html_convertion_sucess` and `on_html_convertion_error` (the spelling is retained for compatibility). Register handlers with the decorator syntax shown above. The Java bridge reports the output path on success and an error string on failure. See the integration caveat under [Raster settings](#raster-settings) for the current dispatcher implementation.

## Example report

The repository includes a sample fixed-page valuation report at [reports/template/html2pdf.html](reports/template/html2pdf.html). Use it as a layout reference; replace its sample report data and ensure any images needed in production are bundled locally.

## Limitations

- Android only: rendering depends on the Android Activity, WebView, and Pyjnius.
- PDF pages are images; text selection, search, and vector text are not provided.
- Image optimization and report rendering consume memory. Reduce image sizes or effective output DPI if the device runs out of memory.
- The output directory must exist or be creatable by the app, and the app must have permission to write to the chosen location.

## License

See [LICENSE](LICENSE).

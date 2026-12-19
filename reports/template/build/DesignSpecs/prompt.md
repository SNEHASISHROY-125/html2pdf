# Task: Build a Production-Ready Fixed-A4 HTML Report

You are an expert HTML/CSS document designer specializing in deterministic, print-ready A4 reports.

Create a complete, standalone HTML report named `report.html` that will be rendered by an Android HTML-to-PDF conversion system using Android WebView.

The report must follow a fixed-page architecture. It must NOT behave like an ordinary responsive webpage or rely on automatic browser pagination to determine the report's page composition.

## 1. Document architecture

Every physical PDF page MUST be represented by one independent HTML container with this exact structure:

```html
<section class="pdf-page">

    <header class="pdf-header">
        <!-- Common company header -->
    </header>

    <main class="pdf-content">
        <!-- Unique page content -->
    </main>

    <footer class="pdf-footer">
        <!-- Common footer -->
    </footer>

</section>
```

One `.pdf-page` element represents exactly one A4 PDF page.

All pages must be explicitly declared in the HTML.

Never allow content from one page to flow into another page container.

Do not rely on automatic content overflow, browser pagination, or arbitrary vertical slicing to compose the report.

## 2. Physical page specification

Use these exact page specifications:

- Paper: A4
- Orientation: Portrait
- Width: 210mm
- Height: 297mm
- Box sizing: border-box
- Top padding: 12mm
- Bottom padding: 12mm
- Left padding: 14mm
- Right padding: 14mm
- Background: white
- Overflow: hidden

Use CSS physical units such as mm and pt for document layout.

Each page must have an exact fixed size.

Do not use screen pixels as the primary document layout unit.

## 3. Common header

Every page must have a consistent header containing:

- Company logo or logo placeholder.
- Company name.
- Report/document title.
- Report identification number.
- Relevant report date or document metadata.

Use a reusable `.pdf-header` class.

The header must have a predictable fixed height and must not expand unpredictably based on content.

## 4. Main content

All unique page content must be inside `.pdf-content`.

Use a consistent layout system with:

- CSS Grid.
- CSS Flexbox.
- Explicit dimensions.
- Controlled margins and padding.
- Predictable typography.
- Consistent section spacing.

The available content area must fit within the physical page.

With the standard header and footer, the available main content height is approximately 241mm.

Never intentionally place content outside this area.

If a section is too large, split it logically between separately declared page containers.

## 5. Common footer

Every page must have a consistent footer containing:

- Company or document identification.
- Confidentiality notice if appropriate.
- Explicit page numbering, such as Page 1 of 4.

Use a reusable `.pdf-footer` class.

The footer must remain inside the A4 page boundary and have a predictable height.

## 6. Typography

Define all typography explicitly.

Suggested defaults:

- Main heading: 20–24pt.
- Section headings: 11–13pt.
- Body text: 9–10pt.
- Table text: 8–9pt.
- Labels: 7–8pt.
- Footer: 7–8pt.

Use a consistent font family, line height, weight and color system.

Avoid depending on browser default typography.

## 7. Tables and structured information

Tables must:

- Fit within the available page width.
- Use predictable column widths.
- Have controlled padding.
- Avoid unexpectedly large row heights.
- Keep headings visually distinct.
- Avoid splitting logically related information across pages.

Use `.keep-together` for sections that should remain intact where practical.

If a table is too long for one page, deliberately divide it into multiple page-specific table sections and repeat its column header.

## 8. Images and external assets

Images must have explicit dimensions or constrained containers.

Use:

- `object-fit: contain` for logos, signatures and documents.
- `object-fit: cover` for photographs.
- Fixed image-box dimensions.
- Relative local paths for bundled assets where possible.

Do not use oversized images unnecessarily.

Do not depend on remote assets being available during offline rendering.

Include descriptive alt attributes.

## 9. CSS requirements

Include a complete internal `<style>` block.

Define:

- Global box sizing.
- Body defaults.
- `.pdf-document`.
- `.pdf-page`.
- `.pdf-header`.
- `.pdf-content`.
- `.pdf-footer`.
- `.keep-together`.
- `.new-page`.

Use:

```css
.pdf-page {
    width: 210mm;
    height: 297mm;
    box-sizing: border-box;
    overflow: hidden;
    display: flex;
    flex-direction: column;
}

.pdf-header {
    flex-shrink: 0;
}

.pdf-content {
    flex: 1;
    min-height: 0;
}

.pdf-footer {
    flex-shrink: 0;
}
```

Include print-specific CSS:

```css
@media print {
    @page {
        size: A4 portrait;
        margin: 0;
    }

    .pdf-page {
        margin: 0;
        break-after: page;
        page-break-after: always;
    }

    .pdf-page:last-child {
        break-after: auto;
        page-break-after: auto;
    }
}
```

Do not depend on unsupported experimental browser features.

## 10. Android WebView compatibility

The HTML will be loaded into Android WebView and converted into a PDF using a custom Java Android renderer.

Therefore:

- Avoid JavaScript-dependent layout.
- Avoid animations and transitions.
- Avoid external fonts that require network access.
- Avoid dynamic viewport-based sizing.
- Avoid browser-only UI elements in the document.
- Avoid CSS that changes page dimensions depending on device screen size.
- Ensure the page has a deterministic layout after assets and fonts finish loading.
- Use ordinary HTML and CSS wherever possible.

## 11. Page overflow validation

Each `.pdf-page` must be independently designed.

Do not assume that `overflow: hidden` means the content fits.

Review each page for:

- Excessive content height.
- Overlapping sections.
- Footer collisions.
- Images exceeding their containers.
- Tables extending beyond the page.
- Text extending beyond the content area.

If content cannot fit, reorganize it across additional explicitly declared pages.

Do not silently discard important information to make a page fit.

## 12. HTML declare its own page count and metadata.

``` html
<div class="pdf-document"
     data-document-type="valuation-report"
     data-page-count="3"
     data-paper="A4"
     data-orientation="portrait">

    <section class="pdf-page" data-page="1">
        ...
    </section>

    <section class="pdf-page" data-page="2">
        ...
    </section>

    <section class="pdf-page" data-page="3">
        ...
    </section>

</div>
```

** data-page-count="3" is a demonstration purpose only will depend on content

This gives custom Java Android renderer a clear contract:
1. Find .pdf-document.
2. Find every .pdf-page.
3. Validate page dimensions and content bounds.
4. Render each page independently.
5. Generate one PDF page for each HTML container.
6. Report any overflow or rendering errors back to Python.

## 13. Browser preview

Provide a browser preview that visually separates pages using a grey background and a subtle shadow.

The visual preview may scale the complete A4 page to fit the browser window, but it must never reflow or alter the internal A4 layout.

Any preview-only controls must be excluded from printing.

## 14. Output requirements

Return:

1. One complete, self-contained HTML file.
2. All CSS inside the HTML file.
3. Clearly identified page containers.
4. Consistent header and footer.
5. Explicit page numbering.
6. No missing or invented external dependencies.
7. A brief explanation of the intended page structure.

Do not return only fragments, snippets, mockups, or pseudocode.

The result must be ready to save as an `.html` file and open in Chrome or Android WebView.

## 15. Most important design rule

Treat the report as a collection of individually designed physical A4 sheets, NOT as a long webpage that happens to be converted into PDF.

Every page must have a deliberate composition, predictable dimensions and explicitly assigned content.

Follow this architecture strictly.
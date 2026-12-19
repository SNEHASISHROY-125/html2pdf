package org.snehasys.pdf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Fixed-A4 HTML-to-PDF renderer.
 *
 * Contract:
 *   .pdf-document[data-page-count]
 *       .pdf-page[data-page]
 *           .pdf-header
 *           .pdf-content
 *           .pdf-footer
 *
 * Each .pdf-page is rendered independently to one A4 PDF page.
 * Output pages are raster images (text is not selectable).
 */
public class HtmlPdfPrinter {

    private static final String TAG = "HtmlPdfPrinter";

    public interface Callback {
        void onSuccess(String path);
        void onError(String error);
    }

    // A4 PDF page in points.
    private static final int PAGE_WIDTH_PT = 595;
    private static final int PAGE_HEIGHT_PT = 842;

    // Raster quality.
    private static final int OUTPUT_DPI = 180;
    private static final int PAGE_JPEG_QUALITY = 90;

    // Image optimization.
    private static final int MAX_IMAGE_DIMENSION = 2400;
    private static final int IMAGE_JPEG_QUALITY = 88;
    private static final int MAX_IMAGE_BYTES = 50 * 1024 * 1024;

    private static final int MAX_WAIT_ATTEMPTS = 120;
    private static final int WAIT_INTERVAL_MS = 250;

    // CSS reference dimensions at 96 CSS px/inch.
    private static final float A4_WIDTH_CSS = 210f * 96f / 25.4f;
    private static final float A4_HEIGHT_CSS = 297f * 96f / 25.4f;
    private static final float PAGE_SIZE_TOLERANCE_CSS = 3.0f;

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ViewGroup rootView;
    private FrameLayout renderHost;
    private WebView webView;

    private Callback callback;
    private File outputFile;

    private boolean finished;
    private boolean pageLoaded;
    private boolean renderingStarted;

    private int viewWidthPx;
    private int outputPageWidthPx;
    private int outputPageHeightPx;

    private float density;
    private float cssToViewScale;

    private final ArrayList<PageInfo> pages = new ArrayList<>();

    private static final class PageInfo {
        final int number;
        final float topCss;
        final float widthCss;
        final float heightCss;

        PageInfo(int number, float topCss, float widthCss, float heightCss) {
            this.number = number;
            this.topCss = topCss;
            this.widthCss = widthCss;
            this.heightCss = heightCss;
        }
    }

    public HtmlPdfPrinter(Activity activity) {
        this.activity = activity;
    }

    // ---------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------

    public void convert(String htmlPath, String pdfPath, Callback callback) {
        handler.post(() -> {
            if (webView != null) {
                if (callback != null) {
                    callback.onError("PDF conversion already running");
                }
                return;
            }

            this.callback = callback;
            finished = false;
            pageLoaded = false;
            renderingStarted = false;
            pages.clear();

            try {
                start(htmlPath, pdfPath);
            } catch (Exception e) {
                fail(e.toString());
            }
        });
    }

    // ---------------------------------------------------------------------
    // Start and WebView setup
    // ---------------------------------------------------------------------

    private void start(String htmlPath, String pdfPath) throws Exception {
        File htmlFile = new File(htmlPath).getAbsoluteFile();
        outputFile = new File(pdfPath).getAbsoluteFile();

        if (!htmlFile.isFile()) {
            throw new Exception("HTML file not found: " + htmlFile);
        }

        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new Exception("Cannot create output directory: " + parent);
        }

        rootView = activity.findViewById(android.R.id.content);
        if (rootView == null) {
            throw new Exception("Activity content view not found");
        }

        density = activity.getResources().getDisplayMetrics().density;

        // 210 mm = 793.70 CSS px at 96 CSS px/inch.
        // WebView's view width is in Android physical pixels.
        viewWidthPx = Math.round(A4_WIDTH_CSS * density);

        outputPageWidthPx = Math.round(PAGE_WIDTH_PT * OUTPUT_DPI / 72f);
        outputPageHeightPx = Math.round(PAGE_HEIGHT_PT * OUTPUT_DPI / 72f);

        Log.d(TAG, "Density: " + density);
        Log.d(TAG, "WebView width px: " + viewWidthPx);
        Log.d(TAG, "A4 CSS dimensions: " + A4_WIDTH_CSS + " x " + A4_HEIGHT_CSS);
        Log.d(TAG, "Raster page: " + outputPageWidthPx + "x" + outputPageHeightPx);

        createRenderHost();
        createWebView();

        File baseDirectory = htmlFile.getParentFile();
        String baseUrl = baseDirectory.toURI().toString();
        if (!baseUrl.endsWith("/")) {
            baseUrl += "/";
        }

        webView.loadDataWithBaseURL(
                baseUrl,
                readHtml(htmlFile),
                "text/html",
                "UTF-8",
                null
        );
    }

    private void createRenderHost() {
        renderHost = new FrameLayout(activity);
        renderHost.setBackgroundColor(Color.WHITE);
        renderHost.setClipChildren(false);
        renderHost.setClipToPadding(false);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                viewWidthPx,
                ViewGroup.LayoutParams.MATCH_PARENT
        );

        rootView.addView(renderHost, 0, params);
        rootView.setClipChildren(false);
        rootView.setClipToPadding(false);
    }

    private void createWebView() {
        webView = new WebView(activity);
        webView.setBackgroundColor(Color.WHITE);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setBlockNetworkImage(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(false);
        settings.setLoadWithOverviewMode(false);

        renderHost.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                return optimizeImageRequest(
                        request.getUrl().toString(),
                        request.getRequestHeaders() == null
                                ? null
                                : request.getRequestHeaders().get("Accept")
                );
            }

            @Override
            @SuppressWarnings("deprecation")
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                return optimizeImageRequest(url, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (finished || pageLoaded) return;
                pageLoaded = true;
                Log.d(TAG, "HTML loaded: " + url);
                injectRendererCss();
            }
        });
    }

    // ---------------------------------------------------------------------
    // Renderer CSS
    // ---------------------------------------------------------------------

    /**
     * Remove browser-preview framing and make the document a deterministic
     * A4 layout. The report itself remains responsible for its page content.
     */
    private void injectRendererCss() {
        String css =
                "html,body{" +
                "margin:0!important;padding:0!important;width:210mm!important;" +
                "min-width:210mm!important;max-width:210mm!important;" +
                "background:#fff!important;overflow:visible!important;}" +
                ".pdf-document{" +
                "width:210mm!important;margin:0!important;padding:0!important;" +
                "transform:none!important;}" +
                ".pdf-page{" +
                "width:210mm!important;height:297mm!important;" +
                "min-height:297mm!important;max-height:297mm!important;" +
                "box-sizing:border-box!important;margin:0!important;" +
                "transform:none!important;box-shadow:none!important;" +
                "overflow:hidden!important;position:relative!important;" +
                "break-after:auto!important;}" +
                ".pdf-page *{-webkit-print-color-adjust:exact!important;" +
                "print-color-adjust:exact!important;}";

        String js =
                "(function(){" +
                "var old=document.getElementById('android-pdf-renderer-style');" +
                "if(old)old.remove();" +
                "var s=document.createElement('style');" +
                "s.id='android-pdf-renderer-style';" +
                "s.textContent=" + JSONObject.quote(css) + ";" +
                "document.head.appendChild(s);" +
                "return true;" +
                "})()";

        webView.evaluateJavascript(js, result -> waitForAssets(0));
    }

    // ---------------------------------------------------------------------
    // Wait for images and fonts
    // ---------------------------------------------------------------------

    private void waitForAssets(int attempt) {
        if (finished || webView == null) return;

        if (attempt >= MAX_WAIT_ATTEMPTS) {
            Log.w(TAG, "Timed out waiting for assets; validating current layout");
            waitForVisualState();
            return;
        }

        String js =
                "(function(){" +
                "if(document.readyState!=='complete')return 'wait';" +
                "if(document.fonts&&document.fonts.status!=='loaded')return 'wait';" +
                "var imgs=Array.prototype.slice.call(document.images);" +
                "return imgs.every(function(i){return i.complete;})?'ready':'wait';" +
                "})()";

        webView.evaluateJavascript(js, result -> {
            if (finished) return;

            if ("\"ready\"".equals(result)) {
                Log.d(TAG, "Assets loaded");
                waitForVisualState();
            } else {
                handler.postDelayed(
                        () -> waitForAssets(attempt + 1),
                        WAIT_INTERVAL_MS
                );
            }
        });
    }

    private void waitForVisualState() {
        if (finished || renderingStarted || webView == null) return;
        renderingStarted = true;

        if (Build.VERSION.SDK_INT >= 23) {
            webView.postVisualStateCallback(100L, new WebView.VisualStateCallback() {
                @Override
                public void onComplete(long requestId) {
                    if (!finished) inspectDocument();
                }
            });
        } else {
            inspectDocument();
        }
    }

    // ---------------------------------------------------------------------
    // DOM contract and overflow validation
    // ---------------------------------------------------------------------

    private void inspectDocument() {
        if (finished || webView == null) return;

        String js =
                "(function(){" +
                "var d=document.querySelector('.pdf-document');" +
                "if(!d)return JSON.stringify({error:'Missing .pdf-document'});" +
                "var nodes=Array.prototype.slice.call(d.querySelectorAll(':scope > .pdf-page'));" +
                "if(!nodes.length)return JSON.stringify({error:'No direct .pdf-page children found'});" +
                "var declared=d.getAttribute('data-page-count');" +
                "var result={declared:declared,pages:[]};" +
                "nodes.forEach(function(p,i){" +
                "var r=p.getBoundingClientRect();" +
                "var c=p.querySelector('.pdf-content');" +
                "var cr=c?c.getBoundingClientRect():null;" +
                "var overflow=c?(c.scrollHeight>c.clientHeight+2):false;" +
                "var header=!!p.querySelector(':scope > .pdf-header');" +
                "var footer=!!p.querySelector(':scope > .pdf-footer');" +
                "result.pages.push({" +
                "number:parseInt(p.getAttribute('data-page')||String(i+1),10)," +
                "top:r.top+window.scrollY,width:r.width,height:r.height," +
                "contentOverflow:overflow," +
                "contentClientHeight:c?c.clientHeight:0," +
                "contentScrollHeight:c?c.scrollHeight:0," +
                "hasHeader:header,hasFooter:footer" +
                "});" +
                "});" +
                "result.actual=nodes.length;" +
                "return JSON.stringify(result);" +
                "})()";

        webView.evaluateJavascript(js, value -> {
            try {
                if (finished) return;

                if (value == null || "null".equals(value)) {
                    throw new Exception("Could not inspect report HTML");
                }

                String jsonText = new JSONArray("[" + value + "]")
                        .getString(0);
                JSONObject data = new JSONObject(jsonText);

                if (data.has("error")) {
                    throw new Exception(data.getString("error"));
                }

                int actual = data.getInt("actual");
                String declaredText = data.optString("declared", "");

                if (!declaredText.isEmpty()) {
                    int declared = Integer.parseInt(declaredText);
                    if (declared != actual) {
                        throw new Exception(
                                "Page count mismatch: data-page-count=" +
                                declared + ", actual .pdf-page elements=" + actual
                        );
                    }
                }

                float scale = webView.getScale();
                if (scale <= 0f) scale = density;
                cssToViewScale = scale;

                JSONArray pageArray = data.getJSONArray("pages");
                pages.clear();

                for (int i = 0; i < pageArray.length(); i++) {
                    JSONObject p = pageArray.getJSONObject(i);

                    int number = p.getInt("number");
                    float top = (float) p.getDouble("top");
                    float width = (float) p.getDouble("width");
                    float height = (float) p.getDouble("height");

                    if (Math.abs(width - A4_WIDTH_CSS) > PAGE_SIZE_TOLERANCE_CSS ||
                            Math.abs(height - A4_HEIGHT_CSS) > PAGE_SIZE_TOLERANCE_CSS) {
                        throw new Exception(
                                "Page " + number + " has incorrect dimensions: " +
                                width + " x " + height + " CSS px; expected about " +
                                A4_WIDTH_CSS + " x " + A4_HEIGHT_CSS
                        );
                    }

                    if (!p.getBoolean("hasHeader") || !p.getBoolean("hasFooter")) {
                        throw new Exception(
                                "Page " + number +
                                " must contain direct .pdf-header and .pdf-footer elements"
                        );
                    }

                    if (p.getBoolean("contentOverflow")) {
                        throw new Exception(
                                "Page " + number + " content overflow: .pdf-content " +
                                "scrollHeight=" + p.getInt("contentScrollHeight") +
                                "px, clientHeight=" + p.getInt("contentClientHeight") +
                                "px. Split or reorganize this page in HTML."
                        );
                    }

                    pages.add(new PageInfo(number, top, width, height));

                    Log.d(TAG, "Validated page " + number +
                            " top=" + top +
                            " size=" + width + "x" + height);
                }

                // Ensure the WebView is tall enough to contain the last page.
                float lastBottomCss = 0f;
                for (PageInfo p : pages) {
                    lastBottomCss = Math.max(lastBottomCss, p.topCss + p.heightCss);
                }

                int requiredHeightPx = (int) Math.ceil(lastBottomCss * cssToViewScale);
                layoutWebView(requiredHeightPx);

            } catch (Exception e) {
                fail("HTML page validation failed: " + e.getMessage());
            }
        });
    }

    private void layoutWebView(int requiredHeightPx) {
        try {
            FrameLayout.LayoutParams hostParams =
                    (FrameLayout.LayoutParams) renderHost.getLayoutParams();
            hostParams.width = viewWidthPx;
            hostParams.height = requiredHeightPx;
            renderHost.setLayoutParams(hostParams);

            FrameLayout.LayoutParams webParams =
                    (FrameLayout.LayoutParams) webView.getLayoutParams();
            webParams.width = viewWidthPx;
            webParams.height = requiredHeightPx;
            webView.setLayoutParams(webParams);

            renderHost.measure(
                    View.MeasureSpec.makeMeasureSpec(viewWidthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(requiredHeightPx, View.MeasureSpec.EXACTLY)
            );
            renderHost.layout(0, 0, viewWidthPx, requiredHeightPx);

            webView.measure(
                    View.MeasureSpec.makeMeasureSpec(viewWidthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(requiredHeightPx, View.MeasureSpec.EXACTLY)
            );
            webView.layout(0, 0, viewWidthPx, requiredHeightPx);

            if (webView.getWidth() != viewWidthPx ||
                    webView.getHeight() != requiredHeightPx) {
                throw new Exception("WebView dimensions mismatch after layout");
            }

            if (Build.VERSION.SDK_INT >= 23) {
                webView.postVisualStateCallback(101L, new WebView.VisualStateCallback() {
                    @Override
                    public void onComplete(long requestId) {
                        if (!finished) renderPagesIndependently();
                    }
                });
            } else {
                renderPagesIndependently();
            }

        } catch (Exception e) {
            fail(e.toString());
        }
    }

    // ---------------------------------------------------------------------
    // Render one DOM page element per PDF page
    // ---------------------------------------------------------------------

    private void renderPagesIndependently() {
        if (finished || webView == null) return;

        ArrayList<byte[]> jpegPages = new ArrayList<>();

        try {
            Log.d(TAG, "Rendering explicit HTML pages: " + pages.size());

            float bitmapScale = outputPageWidthPx / (float) viewWidthPx;

            for (PageInfo page : pages) {
                if (finished) return;

                Bitmap bitmap = Bitmap.createBitmap(
                        outputPageWidthPx,
                        outputPageHeightPx,
                        Bitmap.Config.ARGB_8888
                );

                try {
                    bitmap.eraseColor(Color.WHITE);
                    Canvas canvas = new Canvas(bitmap);
                    canvas.save();

                    // Map the page's top edge to the top of the output bitmap.
                    float pageTopViewPx = page.topCss * cssToViewScale;
                    canvas.scale(bitmapScale, bitmapScale);
                    canvas.translate(0f, -pageTopViewPx);

                    // Clip to exactly one A4 output page.
                    canvas.clipRect(
                            0,
                            pageTopViewPx,
                            viewWidthPx,
                            pageTopViewPx + page.heightCss * cssToViewScale
                    );

                    webView.draw(canvas);
                    canvas.restore();

                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    boolean ok = bitmap.compress(
                            Bitmap.CompressFormat.JPEG,
                            PAGE_JPEG_QUALITY,
                            out
                    );

                    if (!ok) {
                        throw new Exception(
                                "JPEG compression failed for HTML page " + page.number
                        );
                    }

                    byte[] jpeg = out.toByteArray();
                    jpegPages.add(jpeg);

                    Log.d(TAG, "HTML page " + page.number +
                            " -> PDF page, JPEG " + jpeg.length / 1024 + " KB");

                    out.close();

                } finally {
                    bitmap.recycle();
                }
            }

            writeCompactPdf(jpegPages);

        } catch (OutOfMemoryError e) {
            fail("Not enough memory to render report pages. Reduce OUTPUT_DPI or image sizes.");
        } catch (Exception e) {
            fail(e.toString());
        }
    }

    // ---------------------------------------------------------------------
    // Image interception / optimization
    // ---------------------------------------------------------------------

    private WebResourceResponse optimizeImageRequest(String url, String accept) {
        if (finished || url == null) return null;

        String lower = url.toLowerCase(Locale.US);
        if (lower.startsWith("data:") || lower.startsWith("javascript:") ||
                lower.startsWith("blob:")) {
            return null;
        }

        if (lower.contains(".svg") || lower.contains(".gif")) return null;

        boolean imageRequest =
                (accept != null && accept.contains("image/")) ||
                lower.matches(".*\\.(jpg|jpeg|png|webp|bmp)(\\?.*)?$");

        if (!imageRequest) return null;

        HttpURLConnection http = null;

        try {
            URLConnection connection = new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);

            if (connection instanceof HttpURLConnection) {
                http = (HttpURLConnection) connection;
                http.setInstanceFollowRedirects(true);
                http.setRequestProperty("Accept", "image/*,*/*;q=0.8");
            }

            String mime = connection.getContentType();

            try (InputStream in = connection.getInputStream()) {
                byte[] original = readBytes(in);

                if (original.length == 0 || original.length > MAX_IMAGE_BYTES) {
                    return originalResponse(mime, original);
                }

                if (mime != null) {
                    String m = mime.toLowerCase(Locale.US);
                    if (m.contains("svg") || m.contains("gif")) {
                        return originalResponse(mime, original);
                    }
                }

                return compressImage(original, mime, url);
            }

        } catch (Exception e) {
            Log.w(TAG, "Image optimization failed: " + url + " : " + e.getMessage());
            return null; // Let WebView perform its normal request.
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private WebResourceResponse compressImage(byte[] original, String mime, String url) {
        Bitmap bitmap = null;

        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(original, 0, original.length, bounds);

            int width = bounds.outWidth;
            int height = bounds.outHeight;
            String format = bounds.outMimeType;

            if (width <= 0 || height <= 0 || format == null) {
                return originalResponse(mime, original);
            }

            if (!(format.equals("image/jpeg") || format.equals("image/png") ||
                    format.equals("image/webp") || format.equals("image/bmp"))) {
                return originalResponse(mime, original);
            }

            int sample = 1;
            while (Math.max(width, height) / sample > MAX_IMAGE_DIMENSION * 2) {
                sample *= 2;
            }

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;

            bitmap = BitmapFactory.decodeByteArray(
                    original, 0, original.length, options
            );

            if (bitmap == null) return originalResponse(mime, original);

            int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
            if (max > MAX_IMAGE_DIMENSION) {
                float ratio = MAX_IMAGE_DIMENSION / (float) max;
                Bitmap resized = Bitmap.createScaledBitmap(
                        bitmap,
                        Math.max(1, Math.round(bitmap.getWidth() * ratio)),
                        Math.max(1, Math.round(bitmap.getHeight() * ratio)),
                        true
                );

                if (resized != bitmap) {
                    bitmap.recycle();
                    bitmap = resized;
                }
            }

            boolean alpha = bitmap.hasAlpha();
            Bitmap.CompressFormat outFormat = alpha
                    ? Bitmap.CompressFormat.PNG
                    : Bitmap.CompressFormat.JPEG;
            String outMime = alpha ? "image/png" : "image/jpeg";

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            boolean ok = bitmap.compress(
                    outFormat,
                    alpha ? 100 : IMAGE_JPEG_QUALITY,
                    out
            );

            if (!ok) return originalResponse(mime, original);

            byte[] compressed = out.toByteArray();
            if (compressed.length >= original.length) {
                return originalResponse(mime, original);
            }

            float saved = 100f * (1f - compressed.length / (float) original.length);
            Log.d(TAG, "IMAGE OPTIMIZED " + url +
                    " | " + width + "x" + height +
                    " -> " + bitmap.getWidth() + "x" + bitmap.getHeight() +
                    " | saved " + String.format(Locale.US, "%.1f%%", saved));

            return new WebResourceResponse(
                    outMime, null, new ByteArrayInputStream(compressed)
            );

        } catch (OutOfMemoryError e) {
            Log.e(TAG, "Image optimization OOM: " + url);
            return originalResponse(mime, original);
        } catch (Exception e) {
            Log.e(TAG, "Image compression failed: " + e.getMessage());
            return originalResponse(mime, original);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    private WebResourceResponse originalResponse(String mime, byte[] data) {
        String responseMime = mime;
        if (responseMime == null || !responseMime.startsWith("image/")) {
            responseMime = "application/octet-stream";
        }
        return new WebResourceResponse(
                responseMime, null, new ByteArrayInputStream(data)
        );
    }

    private byte[] readBytes(InputStream input) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int count;

        while ((count = input.read(buffer)) != -1) {
            out.write(buffer, 0, count);
            if (out.size() > MAX_IMAGE_BYTES) {
                throw new Exception("Image exceeds 50 MB limit");
            }
        }
        return out.toByteArray();
    }

    // ---------------------------------------------------------------------
    // Read HTML
    // ---------------------------------------------------------------------

    private String readHtml(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8");
        }
    }

    // ---------------------------------------------------------------------
    // PDF writer: one JPEG XObject per explicitly declared HTML page
    // ---------------------------------------------------------------------

    private void writeCompactPdf(ArrayList<byte[]> jpegPages) throws Exception {
        int pageCount = jpegPages.size();
        if (pageCount == 0) throw new Exception("No rendered pages");

        int objectCount = 2 + pageCount * 3;
        long[] offsets = new long[objectCount + 1];

        try (CountingOutputStream out =
                     new CountingOutputStream(new FileOutputStream(outputFile))) {

            out.write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n".getBytes("ISO-8859-1"));

            offsets[1] = out.getCount();
            writeAscii(out,
                    "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

            offsets[2] = out.getCount();
            StringBuilder kids = new StringBuilder();
            for (int i = 0; i < pageCount; i++) {
                kids.append(3 + i * 3).append(" 0 R ");
            }
            writeAscii(out,
                    "2 0 obj\n<< /Type /Pages /Count " + pageCount +
                    " /Kids [" + kids + "] >>\nendobj\n");

            for (int i = 0; i < pageCount; i++) {
                int pageObj = 3 + i * 3;
                int imageObj = pageObj + 1;
                int contentObj = pageObj + 2;
                byte[] jpeg = jpegPages.get(i);

                offsets[pageObj] = out.getCount();
                writeAscii(out,
                        pageObj + " 0 obj\n" +
                        "<< /Type /Page /Parent 2 0 R " +
                        "/MediaBox [0 0 " + PAGE_WIDTH_PT + " " + PAGE_HEIGHT_PT + "] " +
                        "/Resources << /XObject << /Im0 " + imageObj + " 0 R >> >> " +
                        "/Contents " + contentObj + " 0 R >>\nendobj\n");

                offsets[imageObj] = out.getCount();
                writeAscii(out,
                        imageObj + " 0 obj\n" +
                        "<< /Type /XObject /Subtype /Image " +
                        "/Width " + outputPageWidthPx + " " +
                        "/Height " + outputPageHeightPx + " " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 " +
                        "/Filter /DCTDecode /Length " + jpeg.length + " >>\nstream\n");
                out.write(jpeg);
                writeAscii(out, "\nendstream\nendobj\n");

                String content =
                        "q\n" + PAGE_WIDTH_PT + " 0 0 " +
                        PAGE_HEIGHT_PT + " 0 0 cm\n/Im0 Do\nQ\n";
                byte[] contentBytes = content.getBytes(StandardCharsets.US_ASCII);

                offsets[contentObj] = out.getCount();
                writeAscii(out,
                        contentObj + " 0 obj\n<< /Length " + contentBytes.length +
                        " >>\nstream\n");
                out.write(contentBytes);
                writeAscii(out, "endstream\nendobj\n");
            }

            long xrefOffset = out.getCount();
            writeAscii(out, "xref\n0 " + (objectCount + 1) + "\n");
            writeAscii(out, "0000000000 65535 f \n");

            for (int i = 1; i <= objectCount; i++) {
                writeAscii(out, String.format(
                        Locale.US, "%010d 00000 n \n", offsets[i]
                ));
            }

            writeAscii(out,
                    "trailer\n<< /Size " + (objectCount + 1) +
                    " /Root 1 0 R >>\nstartxref\n" + xrefOffset + "\n%%EOF\n");
            out.flush();
        }

        if (!outputFile.isFile() || outputFile.length() == 0) {
            throw new Exception("PDF output is empty");
        }

        Log.d(TAG, "PDF generated: " + outputFile.getAbsolutePath());
        Log.d(TAG, "PDF pages: " + pageCount);
        Log.d(TAG, "PDF bytes: " + outputFile.length());
        Log.d(TAG, "PDF MB: " + String.format(
                Locale.US, "%.2f", outputFile.length() / (1024.0 * 1024.0)
        ));

        finished = true;
        String path = outputFile.getAbsolutePath();
        cleanup();

        Callback cb = callback;
        callback = null;
        if (cb != null) cb.onSuccess(path);
    }

    private static class CountingOutputStream extends OutputStream {
        private final OutputStream output;
        private long count;

        CountingOutputStream(OutputStream output) {
            this.output = output;
        }

        @Override
        public void write(int value) throws IOException {
            output.write(value);
            count++;
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            output.write(data, offset, length);
            count += length;
        }

        @Override
        public void flush() throws IOException {
            output.flush();
        }

        @Override
        public void close() throws IOException {
            output.close();
        }

        long getCount() {
            return count;
        }
    }

    private void writeAscii(OutputStream output, String text) throws IOException {
        output.write(text.getBytes(StandardCharsets.US_ASCII));
    }

    // ---------------------------------------------------------------------
    // Cleanup and error handling
    // ---------------------------------------------------------------------

    private void cleanup() {
        if (renderHost != null) {
            if (renderHost.getParent() instanceof ViewGroup) {
                ((ViewGroup) renderHost.getParent()).removeView(renderHost);
            }
            renderHost = null;
        }

        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }

        rootView = null;
        pages.clear();
    }

    private void fail(String error) {
        if (finished) return;

        Log.e(TAG, error);
        finished = true;
        cleanup();

        Callback cb = callback;
        callback = null;
        if (cb != null) cb.onError(error);
    }
}

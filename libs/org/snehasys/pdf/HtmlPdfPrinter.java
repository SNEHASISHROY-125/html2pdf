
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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Locale;

public class HtmlPdfPrinter {

    private static final String TAG = "HtmlPdfPrinter";

    public interface Callback {
        void onSuccess(String path);
        void onError(String error);
    }

    // A4 dimensions in PDF points.
    private static final int PAGE_WIDTH = 595;
    private static final int PAGE_HEIGHT = 842;

    /*
     * Final PDF raster resolution.
     *
     * 150 DPI:
     * A4 = approximately 1240 x 1754 pixels.
     *
     * Increase to 180 or 200 for sharper text.
     */
    private static final int OUTPUT_DPI = 180;

    // Final page JPEG quality.
    private static final int PAGE_JPEG_QUALITY = 88;

    // HTML image optimization.
    private static final int MAX_IMAGE_DIMENSION = 2400;
    private static final int IMAGE_JPEG_QUALITY = 88;
    private static final int MAX_IMAGE_BYTES = 50 * 1024 * 1024;

    private static final int MAX_WAIT_ATTEMPTS = 120;
    private static final int WAIT_INTERVAL = 250;

    private final Activity activity;

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private ViewGroup rootView;
    private FrameLayout renderHost;
    private WebView webView;

    private Callback callback;
    private File outputFile;

    private boolean finished;
    private boolean pageLoaded;
    private boolean renderingStarted;

    private int viewWidth;
    private int contentHeight;

    private int outputPageWidth;
    private int outputPageHeight;

    private float sourcePageHeight;

    public HtmlPdfPrinter(Activity activity) {
        this.activity = activity;
    }

    // =========================================================
    // PUBLIC API
    // =========================================================

    public void convert(
            String htmlPath,
            String pdfPath,
            Callback callback
    ) {
        handler.post(() -> {

            if (webView != null) {
                callback.onError(
                        "PDF conversion already running"
                );
                return;
            }

            this.callback = callback;

            finished = false;
            pageLoaded = false;
            renderingStarted = false;

            try {
                start(htmlPath, pdfPath);

            } catch (Exception e) {
                fail(e.toString());
            }
        });
    }

    // =========================================================
    // START
    // =========================================================

    private void start(
            String htmlPath,
            String pdfPath
    ) throws Exception {

        File htmlFile = new File(htmlPath);

        outputFile = new File(pdfPath).getAbsoluteFile();

        if (!htmlFile.exists()) {
            throw new Exception(
                    "HTML file not found: " + htmlPath
            );
        }

        File outputDirectory = outputFile.getParentFile();

        if (outputDirectory != null &&
                !outputDirectory.exists()) {

            if (!outputDirectory.mkdirs() &&
                    !outputDirectory.exists()) {

                throw new Exception(
                        "Cannot create output directory"
                );
            }
        }

        rootView = activity.findViewById(
                android.R.id.content
        );

        if (rootView == null) {
            throw new Exception(
                    "Activity content view not found"
            );
        }

        float density = activity.getResources()
                .getDisplayMetrics().density;

        /*
         * Keep the original WebView CSS layout width.
         */
        viewWidth = Math.round(
                (PAGE_WIDTH / 0.75f) * density
        );

        /*
         * Calculate final output bitmap dimensions.
         */
        outputPageWidth = Math.round(
                PAGE_WIDTH * OUTPUT_DPI / 72f
        );

        outputPageHeight = Math.round(
                PAGE_HEIGHT * OUTPUT_DPI / 72f
        );

        Log.d(TAG, "Density: " + density);
        Log.d(TAG, "WebView width: " + viewWidth);

        Log.d(TAG,
                "Output DPI: " + OUTPUT_DPI);

        Log.d(TAG,
                "Output page: " +
                outputPageWidth + "x" +
                outputPageHeight);

        createRenderHost();
        createWebView();

        File baseDirectory =
                htmlFile.getAbsoluteFile().getParentFile();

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

    // =========================================================
    // RENDER HOST
    // =========================================================

    private void createRenderHost() {

        renderHost = new FrameLayout(activity);

        renderHost.setBackgroundColor(Color.WHITE);
        renderHost.setClipChildren(false);
        renderHost.setClipToPadding(false);

        FrameLayout.LayoutParams params =
                new FrameLayout.LayoutParams(
                        viewWidth,
                        ViewGroup.LayoutParams.MATCH_PARENT
                );

        rootView.addView(renderHost, 0, params);

        rootView.setClipChildren(false);
        rootView.setClipToPadding(false);
    }

    // =========================================================
    // WEBVIEW
    // =========================================================

    private void createWebView() {

        webView = new WebView(activity);

        webView.setBackgroundColor(Color.WHITE);

        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        webView.setLayerType(
                View.LAYER_TYPE_SOFTWARE,
                null
        );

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

        FrameLayout.LayoutParams params =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                );

        renderHost.addView(webView, params);

        webView.setWebViewClient(new WebViewClient() {

            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view,
                    WebResourceRequest request
            ) {
                String url = request.getUrl().toString();

                String accept = null;

                if (request.getRequestHeaders() != null) {
                    accept = request.getRequestHeaders()
                            .get("Accept");
                }

                return optimizeImageRequest(url, accept);
            }

            @Override
            @SuppressWarnings("deprecation")
            public WebResourceResponse shouldInterceptRequest(
                    WebView view,
                    String url
            ) {
                return optimizeImageRequest(url, null);
            }

            @Override
            public void onPageFinished(
                    WebView view,
                    String url
            ) {
                if (finished || pageLoaded) {
                    return;
                }

                pageLoaded = true;

                Log.d(TAG, "HTML page loaded");

                injectPdfCss();
            }
        });
    }

    // =========================================================
    // IMAGE INTERCEPTION
    // =========================================================

    private WebResourceResponse optimizeImageRequest(
            String url,
            String accept
    ) {

        if (finished || url == null) {
            return null;
        }

        String lower = url.toLowerCase(Locale.US);

        if (lower.startsWith("data:") ||
                lower.startsWith("javascript:") ||
                lower.startsWith("blob:")) {
            return null;
        }

        // Leave SVG and GIF untouched.
        if (lower.contains(".svg") ||
                lower.contains(".gif")) {
            return null;
        }

        boolean imageRequest =
                (accept != null && accept.contains("image/")) ||
                lower.matches(
                        ".*\\.(jpg|jpeg|png|webp|bmp)(\\?.*)?$"
                );

        if (!imageRequest) {
            return null;
        }

        HttpURLConnection http = null;

        try {

            URL imageUrl = new URL(url);

            URLConnection connection =
                    imageUrl.openConnection();

            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);

            if (connection instanceof HttpURLConnection) {

                http = (HttpURLConnection) connection;

                http.setInstanceFollowRedirects(true);

                http.setRequestProperty(
                        "Accept",
                        "image/*,*/*;q=0.8"
                );
            }

            String mime = connection.getContentType();

            try (InputStream input =
                         connection.getInputStream()) {

                byte[] original = readBytes(input);

                if (original.length == 0) {
                    return null;
                }

                if (original.length > MAX_IMAGE_BYTES) {
                    return originalResponse(mime, original);
                }

                if (mime != null) {

                    String lowerMime =
                            mime.toLowerCase(Locale.US);

                    if (lowerMime.contains("svg") ||
                            lowerMime.contains("gif")) {

                        return originalResponse(mime, original);
                    }
                }

                return compressImage(original, mime, url);
            }

        } catch (Exception e) {

            Log.w(TAG,
                    "Image optimization failed: " +
                    url + " : " + e.getMessage());

            return null;

        } finally {

            if (http != null) {
                http.disconnect();
            }
        }
    }

    // =========================================================
    // COMPRESS HTML IMAGES
    // =========================================================

    private WebResourceResponse compressImage(
            byte[] original,
            String originalMime,
            String url
    ) {

        Bitmap bitmap = null;

        try {

            BitmapFactory.Options bounds =
                    new BitmapFactory.Options();

            bounds.inJustDecodeBounds = true;

            BitmapFactory.decodeByteArray(
                    original,
                    0,
                    original.length,
                    bounds
            );

            int width = bounds.outWidth;
            int height = bounds.outHeight;

            if (width <= 0 || height <= 0) {
                return originalResponse(originalMime, original);
            }

            String format = bounds.outMimeType;

            if (format == null ||
                    !(format.equals("image/jpeg") ||
                      format.equals("image/png") ||
                      format.equals("image/webp") ||
                      format.equals("image/bmp"))) {

                return originalResponse(originalMime, original);
            }

            int sampleSize = 1;

            while (Math.max(width, height) / sampleSize
                    > MAX_IMAGE_DIMENSION * 2) {

                sampleSize *= 2;
            }

            BitmapFactory.Options options =
                    new BitmapFactory.Options();

            options.inSampleSize = sampleSize;
            options.inPreferredConfig =
                    Bitmap.Config.ARGB_8888;

            bitmap = BitmapFactory.decodeByteArray(
                    original,
                    0,
                    original.length,
                    options
            );

            if (bitmap == null) {
                return originalResponse(originalMime, original);
            }

            int maxDimension = Math.max(
                    bitmap.getWidth(),
                    bitmap.getHeight()
            );

            if (maxDimension > MAX_IMAGE_DIMENSION) {

                float ratio =
                        (float) MAX_IMAGE_DIMENSION / maxDimension;

                int newWidth = Math.max(
                        1,
                        Math.round(bitmap.getWidth() * ratio)
                );

                int newHeight = Math.max(
                        1,
                        Math.round(bitmap.getHeight() * ratio)
                );

                Bitmap resized = Bitmap.createScaledBitmap(
                        bitmap,
                        newWidth,
                        newHeight,
                        true
                );

                if (resized != bitmap) {
                    bitmap.recycle();
                    bitmap = resized;
                }
            }

            ByteArrayOutputStream output =
                    new ByteArrayOutputStream();

            boolean transparent = bitmap.hasAlpha();

            Bitmap.CompressFormat outputFormat =
                    transparent
                    ? Bitmap.CompressFormat.PNG
                    : Bitmap.CompressFormat.JPEG;

            String outputMime =
                    transparent ? "image/png" : "image/jpeg";

            boolean success = bitmap.compress(
                    outputFormat,
                    transparent ? 100 : IMAGE_JPEG_QUALITY,
                    output
            );

            if (!success) {
                return originalResponse(originalMime, original);
            }

            byte[] compressed = output.toByteArray();

            if (compressed.length >= original.length) {
                return originalResponse(originalMime, original);
            }

            float reduction =
                    100f * (1f -
                    ((float) compressed.length / original.length));

            Log.d(TAG,
                    "IMAGE OPTIMIZED: " + url +
                    " | " + width + "x" + height +
                    " -> " + bitmap.getWidth() +
                    "x" + bitmap.getHeight() +
                    " | " + original.length / 1024 +
                    " KB -> " + compressed.length / 1024 +
                    " KB | saved " +
                    String.format(Locale.US, "%.1f%%", reduction));

            return new WebResourceResponse(
                    outputMime,
                    null,
                    new ByteArrayInputStream(compressed)
            );

        } catch (OutOfMemoryError error) {

            Log.e(TAG,
                    "Image optimization ran out of memory: " + url);

            return originalResponse(originalMime, original);

        } catch (Exception e) {

            Log.e(TAG,
                    "Image compression error: " + e.getMessage());

            return originalResponse(originalMime, original);

        } finally {

            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    // =========================================================
    // ORIGINAL IMAGE RESPONSE
    // =========================================================

    private WebResourceResponse originalResponse(
            String mime,
            byte[] data
    ) {

        String responseMime = mime;

        if (responseMime == null ||
                !responseMime.startsWith("image/")) {

            responseMime = "application/octet-stream";
        }

        return new WebResourceResponse(
                responseMime,
                null,
                new ByteArrayInputStream(data)
        );
    }

    // =========================================================
    // READ IMAGE BYTES
    // =========================================================

    private byte[] readBytes(InputStream input)
            throws Exception {

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        byte[] buffer = new byte[16384];

        int count;

        while ((count = input.read(buffer)) != -1) {

            output.write(buffer, 0, count);

            if (output.size() > MAX_IMAGE_BYTES) {
                throw new Exception(
                        "Image exceeds 50 MB limit"
                );
            }
        }

        return output.toByteArray();
    }

    // =========================================================
    // READ HTML
    // =========================================================

    private String readHtml(File file) throws Exception {

        FileInputStream input =
                new FileInputStream(file);

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        try {

            byte[] buffer = new byte[8192];

            int count;

            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }

            return output.toString("UTF-8");

        } finally {

            input.close();
            output.close();
        }
    }

    // =========================================================
    // INJECT CSS
    // =========================================================

    private void injectPdfCss() {

        String js =
                "(function() {" +

                "var style = document.createElement('style');" +

                "style.id = 'android-pdf-style';" +

                "style.innerHTML = `" +

                "html, body {" +
                " width:100% !important;" +
                " max-width:none !important;" +
                " margin:0 !important;" +
                " box-sizing:border-box !important;" +
                "}" +

                "body {" +
                " padding:20px !important;" +
                " box-shadow:none !important;" +
                " -webkit-print-color-adjust:exact !important;" +
                " print-color-adjust:exact !important;" +
                "}" +

                "*, *::before, *::after {" +
                " -webkit-print-color-adjust:exact !important;" +
                " print-color-adjust:exact !important;" +
                "}" +

                ".rating-bars," +
                ".info-box," +
                ".container_table," +
                ".container_condition," +
                ".gallery-frame {" +
                " break-inside:avoid;" +
                "}" +

                "`;" +

                "document.head.appendChild(style);" +

                "return true;" +

                "})()";

        webView.evaluateJavascript(
                js,
                result -> waitForAssets(0)
        );
    }

    // =========================================================
    // WAIT FOR IMAGES / FONTS
    // =========================================================

    private void waitForAssets(int attempt) {

        if (finished || webView == null) {
            return;
        }

        if (attempt >= MAX_WAIT_ATTEMPTS) {

            Log.w(TAG, "Asset wait timeout");

            waitForVisualState();
            return;
        }

        String js =
                "(function() {" +

                "if (document.readyState !== 'complete') " +
                "return 'wait';" +

                "if (document.fonts && " +
                "document.fonts.status !== 'loaded') " +
                "return 'wait';" +

                "var images = Array.from(document.images);" +

                "return images.every(function(img) {" +
                "return img.complete;" +
                "}) ? 'ready' : 'wait';" +

                "})()";

        webView.evaluateJavascript(
                js,
                result -> {

                    if (finished) return;

                    if ("\"ready\"".equals(result)) {

                        Log.d(TAG, "Assets loaded");

                        waitForVisualState();

                    } else {

                        handler.postDelayed(
                                () -> waitForAssets(attempt + 1),
                                WAIT_INTERVAL
                        );
                    }
                }
        );
    }

    // =========================================================
    // WAIT FOR WEBVIEW VISUAL STATE
    // =========================================================

    private void waitForVisualState() {

        if (finished || renderingStarted) {
            return;
        }

        renderingStarted = true;

        if (Build.VERSION.SDK_INT >= 23) {

            webView.postVisualStateCallback(
                    1L,
                    new WebView.VisualStateCallback() {

                        @Override
                        public void onComplete(long requestId) {

                            if (!finished) {
                                prepareLayout();
                            }
                        }
                    }
            );

        } else {

            prepareLayout();
        }
    }

    // =========================================================
    // PREPARE FULL WEBVIEW LAYOUT
    // =========================================================

    private void prepareLayout() {

        if (finished || webView == null) {
            return;
        }

        try {

            contentHeight = Math.round(
                    webView.getContentHeight()
                    * webView.getScale()
            );

            if (contentHeight <= 0) {
                throw new Exception(
                        "Invalid WebView content height"
                );
            }

            Log.d(TAG,
                    "Content height: " + contentHeight);

            FrameLayout.LayoutParams hostParams =
                    (FrameLayout.LayoutParams)
                    renderHost.getLayoutParams();

            hostParams.width = viewWidth;
            hostParams.height = contentHeight;

            renderHost.setLayoutParams(hostParams);

            FrameLayout.LayoutParams webParams =
                    (FrameLayout.LayoutParams)
                    webView.getLayoutParams();

            webParams.width = viewWidth;
            webParams.height = contentHeight;

            webView.setLayoutParams(webParams);

            renderHost.measure(
                    View.MeasureSpec.makeMeasureSpec(
                            viewWidth,
                            View.MeasureSpec.EXACTLY
                    ),
                    View.MeasureSpec.makeMeasureSpec(
                            contentHeight,
                            View.MeasureSpec.EXACTLY
                    )
            );

            renderHost.layout(
                    0,
                    0,
                    viewWidth,
                    contentHeight
            );

            webView.measure(
                    View.MeasureSpec.makeMeasureSpec(
                            viewWidth,
                            View.MeasureSpec.EXACTLY
                    ),
                    View.MeasureSpec.makeMeasureSpec(
                            contentHeight,
                            View.MeasureSpec.EXACTLY
                    )
            );

            webView.layout(
                    0,
                    0,
                    viewWidth,
                    contentHeight
            );

            Log.d(TAG,
                    "Actual WebView width: " +
                    webView.getWidth());

            Log.d(TAG,
                    "Actual WebView height: " +
                    webView.getHeight());

            if (webView.getWidth() != viewWidth ||
                    webView.getHeight() != contentHeight) {

                throw new Exception(
                        "WebView dimensions mismatch"
                );
            }

            /*
             * Source height corresponding to one A4 page.
             */
            sourcePageHeight =
                    PAGE_HEIGHT * (viewWidth / (float) PAGE_WIDTH);

            waitForFinalVisualState();

        } catch (Exception e) {

            fail(e.toString());
        }
    }

    // =========================================================
    // WAIT AFTER RESIZING
    // =========================================================

    private void waitForFinalVisualState() {

        if (Build.VERSION.SDK_INT >= 23) {

            webView.postVisualStateCallback(
                    2L,
                    new WebView.VisualStateCallback() {

                        @Override
                        public void onComplete(long requestId) {

                            if (!finished) {
                                renderPages();
                            }
                        }
                    }
            );

        } else {

            renderPages();
        }
    }

    // =========================================================
    // RENDER EACH PAGE TO JPEG
    // =========================================================

    private void renderPages() {

        if (finished || webView == null) {
            return;
        }

        ArrayList<byte[]> jpegPages =
                new ArrayList<>();

        try {

            int pageCount = (int) Math.ceil(
                    contentHeight / sourcePageHeight
            );

            Log.d(TAG, "PDF pages: " + pageCount);

            Log.d(TAG,
                    "Raster page size: " +
                    outputPageWidth + "x" +
                    outputPageHeight);

            /*
             * Scale from the full WebView width to the
             * requested 150-DPI output width.
             */
            float bitmapScale =
                    outputPageWidth / (float) viewWidth;

            for (int i = 0; i < pageCount; i++) {

                if (finished) return;

                Bitmap pageBitmap = Bitmap.createBitmap(
                        outputPageWidth,
                        outputPageHeight,
                        Bitmap.Config.ARGB_8888
                );

                try {

                    pageBitmap.eraseColor(Color.WHITE);

                    Canvas canvas =
                            new Canvas(pageBitmap);

                    canvas.save();

                    canvas.scale(
                            bitmapScale,
                            bitmapScale
                    );

                    canvas.translate(
                            0,
                            -i * sourcePageHeight
                    );

                    /*
                     * Draw only the visible slice of the
                     * complete WebView into this page bitmap.
                     */
                    webView.draw(canvas);

                    canvas.restore();

                    ByteArrayOutputStream jpegOutput =
                            new ByteArrayOutputStream();

                    boolean compressed =
                            pageBitmap.compress(
                                    Bitmap.CompressFormat.JPEG,
                                    PAGE_JPEG_QUALITY,
                                    jpegOutput
                            );

                    if (!compressed) {
                        throw new Exception(
                                "Page JPEG compression failed: " +
                                (i + 1)
                        );
                    }

                    byte[] jpeg = jpegOutput.toByteArray();

                    jpegPages.add(jpeg);

                    Log.d(TAG,
                            "Page " + (i + 1) +
                            " JPEG size: " +
                            jpeg.length / 1024 + " KB");

                    jpegOutput.close();

                } finally {

                    pageBitmap.recycle();
                }
            }

            /*
             * All page JPEGs are ready.
             * Assemble a compact PDF with DCTDecode images.
             */
            writeCompactPdf(jpegPages);

        } catch (OutOfMemoryError e) {

            fail(
                    "Not enough memory to rasterize PDF pages. " +
                    "Try reducing OUTPUT_DPI to 120."
            );

        } catch (Exception e) {

            fail(e.toString());
        }
    }

    // =========================================================
    // COMPACT PDF WRITER
    // =========================================================

    private void writeCompactPdf(
            ArrayList<byte[]> jpegPages
    ) throws Exception {

        int pageCount = jpegPages.size();

        if (pageCount == 0) {
            throw new Exception("No rendered pages");
        }

        /*
         * Objects:
         * 1 = Catalog
         * 2 = Pages
         *
         * Every page uses:
         * 3 objects: Page, Image, Content stream.
         */
        int objectCount = 2 + pageCount * 3;

        long[] offsets = new long[objectCount + 1];

        try (CountingOutputStream output =
                     new CountingOutputStream(
                             new FileOutputStream(outputFile)
                     )) {

            // PDF header.
            output.write(
                    "%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n"
                            .getBytes("ISO-8859-1")
            );

            // -------------------------------------------------
            // Object 1: Catalog
            // -------------------------------------------------

            offsets[1] = output.getCount();

            writeAscii(
                    output,
                    "1 0 obj\n" +
                    "<< /Type /Catalog /Pages 2 0 R >>\n" +
                    "endobj\n"
            );

            // -------------------------------------------------
            // Object 2: Pages
            // -------------------------------------------------

            offsets[2] = output.getCount();

            StringBuilder kids = new StringBuilder();

            for (int i = 0; i < pageCount; i++) {

                int pageObject = 3 + i * 3;

                kids.append(pageObject)
                        .append(" 0 R ");
            }

            writeAscii(
                    output,
                    "2 0 obj\n" +
                    "<< /Type /Pages /Count " +
                    pageCount +
                    " /Kids [" + kids + "] >>\n" +
                    "endobj\n"
            );

            // -------------------------------------------------
            // Page objects, JPEG objects, content objects
            // -------------------------------------------------

            for (int i = 0; i < pageCount; i++) {

                int pageObject = 3 + i * 3;
                int imageObject = pageObject + 1;
                int contentObject = pageObject + 2;

                byte[] jpeg = jpegPages.get(i);

                // Page object.
                offsets[pageObject] = output.getCount();

                writeAscii(
                        output,
                        pageObject + " 0 obj\n" +
                        "<< /Type /Page " +
                        "/Parent 2 0 R " +
                        "/MediaBox [0 0 " +
                        PAGE_WIDTH + " " +
                        PAGE_HEIGHT + "] " +

                        "/Resources << " +
                        "/XObject << " +
                        "/Im0 " + imageObject + " 0 R " +
                        ">> >> " +

                        "/Contents " + contentObject + " 0 R " +
                        ">>\n" +
                        "endobj\n"
                );

                // JPEG image XObject.
                offsets[imageObject] = output.getCount();

                writeAscii(
                        output,
                        imageObject + " 0 obj\n" +
                        "<< /Type /XObject " +
                        "/Subtype /Image " +
                        "/Width " + outputPageWidth + " " +
                        "/Height " + outputPageHeight + " " +
                        "/ColorSpace /DeviceRGB " +
                        "/BitsPerComponent 8 " +
                        "/Filter /DCTDecode " +
                        "/Length " + jpeg.length +
                        " >>\n" +
                        "stream\n"
                );

                output.write(jpeg);

                writeAscii(
                        output,
                        "\nendstream\nendobj\n"
                );

                // Page content stream.
                String content =
                        "q\n" +
                        PAGE_WIDTH + " 0 0 " +
                        PAGE_HEIGHT + " 0 0 cm\n" +
                        "/Im0 Do\n" +
                        "Q\n";

                byte[] contentBytes =
                        content.getBytes(
                                StandardCharsets.US_ASCII
                        );

                offsets[contentObject] = output.getCount();

                writeAscii(
                        output,
                        contentObject + " 0 obj\n" +
                        "<< /Length " +
                        contentBytes.length +
                        " >>\n" +
                        "stream\n"
                );

                output.write(contentBytes);

                writeAscii(
                        output,
                        "endstream\nendobj\n"
                );
            }

            // -------------------------------------------------
            // Cross-reference table
            // -------------------------------------------------

            long xrefOffset = output.getCount();

            writeAscii(
                    output,
                    "xref\n0 " + (objectCount + 1) + "\n"
            );

            writeAscii(
                    output,
                    "0000000000 65535 f \n"
            );

            for (int i = 1; i <= objectCount; i++) {

                String entry = String.format(
                        Locale.US,
                        "%010d 00000 n \n",
                        offsets[i]
                );

                writeAscii(output, entry);
            }

            // -------------------------------------------------
            // Trailer
            // -------------------------------------------------

            writeAscii(
                    output,
                    "trailer\n" +
                    "<< /Size " + (objectCount + 1) +
                    " /Root 1 0 R >>\n" +
                    "startxref\n" +
                    xrefOffset + "\n" +
                    "%%EOF\n"
            );

            output.flush();
        }

        if (!outputFile.exists() ||
                outputFile.length() == 0) {

            throw new Exception(
                    "PDF output is empty"
            );
        }

        Log.d(TAG,
                "PDF generated: " +
                outputFile.getAbsolutePath());

        Log.d(TAG,
                "PDF bytes: " +
                outputFile.length());

        Log.d(TAG,
                "PDF MB: " +
                String.format(
                        Locale.US,
                        "%.2f",
                        outputFile.length() / (1024.0 * 1024.0)
                ));

        finished = true;

        String path = outputFile.getAbsolutePath();

        cleanup();

        Callback cb = callback;
        callback = null;

        if (cb != null) {
            cb.onSuccess(path);
        }
    }

    // =========================================================
    // COUNTING OUTPUT STREAM
    // =========================================================

    private static class CountingOutputStream
            extends OutputStream {

        private final OutputStream output;
        private long count = 0;

        CountingOutputStream(OutputStream output) {
            this.output = output;
        }

        @Override
        public void write(int value) throws IOException {
            output.write(value);
            count++;
        }

        @Override
        public void write(
                byte[] data,
                int offset,
                int length
        ) throws IOException {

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

    // =========================================================
    // WRITE ASCII
    // =========================================================

    private void writeAscii(
            OutputStream output,
            String text
    ) throws IOException {

        output.write(
                text.getBytes(StandardCharsets.US_ASCII)
        );
    }

    // =========================================================
    // CLEANUP
    // =========================================================

    private void cleanup() {

        if (renderHost != null) {

            if (renderHost.getParent() instanceof ViewGroup) {

                ViewGroup parent =
                        (ViewGroup) renderHost.getParent();

                parent.removeView(renderHost);
            }

            renderHost = null;
        }

        if (webView != null) {

            webView.stopLoading();
            webView.destroy();
            webView = null;
        }

        rootView = null;
    }

    // =========================================================
    // ERROR
    // =========================================================

    private void fail(String error) {

        if (finished) return;

        Log.e(TAG, error);

        finished = true;

        cleanup();

        Callback cb = callback;
        callback = null;

        if (cb != null) {
            cb.onError(error);
        }
    }
}

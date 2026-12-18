package com.racso.player;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serves active local HTML files and SAF document trees under https://racso.local/
 * with strict path containment, accurate MIME types, and O(1) seekable HTTP Range streaming.
 */
final class VirtualHostBridge {

    enum Mode {
        NONE,
        SINGLE_CONTENT,
        SINGLE_FILE,
        SAF_TREE
    }

    static final class DocNode {
        final String documentId;
        final String name;
        final String mimeType;
        final long size;
        final long lastModified;
        final boolean isDirectory;

        DocNode(String documentId, String name, String mimeType, long size, long lastModified, boolean isDirectory) {
            this.documentId = documentId;
            this.name = name;
            this.mimeType = mimeType;
            this.size = size;
            this.lastModified = lastModified;
            this.isDirectory = isDirectory;
        }
    }

    static final class MountInfo {
        final Mode mode;
        final String entryUrl;
        final String entryRelativePath;
        final String title;
        final String subtitle;
        final Uri sourceUri;

        MountInfo(Mode mode, String entryUrl, String entryRelativePath, String title, String subtitle, Uri sourceUri) {
            this.mode = mode;
            this.entryUrl = entryUrl;
            this.entryRelativePath = entryRelativePath;
            this.title = title;
            this.subtitle = subtitle;
            this.sourceUri = sourceUri;
        }
    }

    private static final Map<String, String> EXTRA_MIMES = new HashMap<String, String>();

    static {
        EXTRA_MIMES.put("html", "text/html");
        EXTRA_MIMES.put("htm", "text/html");
        EXTRA_MIMES.put("xhtml", "application/xhtml+xml");
        EXTRA_MIMES.put("js", "application/javascript");
        EXTRA_MIMES.put("mjs", "application/javascript");
        EXTRA_MIMES.put("cjs", "application/javascript");
        EXTRA_MIMES.put("css", "text/css");
        EXTRA_MIMES.put("json", "application/json");
        EXTRA_MIMES.put("map", "application/json");
        EXTRA_MIMES.put("svg", "image/svg+xml");
        EXTRA_MIMES.put("png", "image/png");
        EXTRA_MIMES.put("jpg", "image/jpeg");
        EXTRA_MIMES.put("jpeg", "image/jpeg");
        EXTRA_MIMES.put("gif", "image/gif");
        EXTRA_MIMES.put("webp", "image/webp");
        EXTRA_MIMES.put("avif", "image/avif");
        EXTRA_MIMES.put("ico", "image/x-icon");
        EXTRA_MIMES.put("mp4", "video/mp4");
        EXTRA_MIMES.put("m4v", "video/mp4");
        EXTRA_MIMES.put("webm", "video/webm");
        EXTRA_MIMES.put("ogv", "video/ogg");
        EXTRA_MIMES.put("mov", "video/quicktime");
        EXTRA_MIMES.put("mp3", "audio/mpeg");
        EXTRA_MIMES.put("m4a", "audio/mp4");
        EXTRA_MIMES.put("wav", "audio/wav");
        EXTRA_MIMES.put("ogg", "audio/ogg");
        EXTRA_MIMES.put("oga", "audio/ogg");
        EXTRA_MIMES.put("flac", "audio/flac");
        EXTRA_MIMES.put("aac", "audio/aac");
        EXTRA_MIMES.put("woff", "font/woff");
        EXTRA_MIMES.put("woff2", "font/woff2");
        EXTRA_MIMES.put("ttf", "font/ttf");
        EXTRA_MIMES.put("otf", "font/otf");
        EXTRA_MIMES.put("wasm", "application/wasm");
        EXTRA_MIMES.put("glb", "model/gltf-binary");
        EXTRA_MIMES.put("gltf", "model/gltf+json");
        EXTRA_MIMES.put("bin", "application/octet-stream");
        EXTRA_MIMES.put("vtt", "text/vtt");
        EXTRA_MIMES.put("srt", "text/plain");
        EXTRA_MIMES.put("txt", "text/plain");
        EXTRA_MIMES.put("xml", "application/xml");
        EXTRA_MIMES.put("csv", "text/csv");
        EXTRA_MIMES.put("pdf", "application/pdf");
    }

    private final Context appContext;

    private volatile Mode mode = Mode.NONE;
    private volatile Uri singleContentUri;
    private volatile File singleLocalFile;
    private volatile String singleMountedPath;
    private volatile Uri treeUri;
    private volatile String treeRootDocId;
    private volatile String entryRelativePath;
    private volatile String activeTitle;

    // Cache of directory documentId -> (childName -> DocNode), cleared on mount/reload
    private final ConcurrentHashMap<String, Map<String, DocNode>> dirCache =
            new ConcurrentHashMap<String, Map<String, DocNode>>();

    VirtualHostBridge(Context context) {
        this.appContext = context.getApplicationContext();
    }

    synchronized void unmount() {
        mode = Mode.NONE;
        singleContentUri = null;
        singleLocalFile = null;
        singleMountedPath = null;
        treeUri = null;
        treeRootDocId = null;
        entryRelativePath = null;
        activeTitle = null;
        dirCache.clear();
    }

    void invalidateCache() {
        dirCache.clear();
    }

    boolean isLocalMounted() {
        return mode != Mode.NONE;
    }

    Mode getMode() {
        return mode;
    }

    String getActiveTitle() {
        return activeTitle == null ? "" : activeTitle;
    }

    String getEntryRelativePath() {
        return entryRelativePath;
    }

    Uri getTreeUri() {
        return treeUri;
    }

    synchronized MountInfo mountSingleContent(Uri uri, String fallbackName) throws IOException {
        if (uri == null) {
            throw new IOException("无效的文件地址。");
        }
        String displayName = queryDisplayName(uri);
        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = (fallbackName != null && !fallbackName.trim().isEmpty()) ? fallbackName : "index.html";
        }
        String mime = appContext.getContentResolver().getType(uri);
        if (!TargetValidator.isHtmlFileName(displayName) && !TargetValidator.isHtmlMime(mime)) {
            throw new IOException("仅支持打开 .html 或 .htm 格式的本地文件。");
        }

        // Verify readable immediately
        InputStream probe = null;
        try {
            probe = appContext.getContentResolver().openInputStream(uri);
            if (probe == null) {
                throw new IOException("无法读取所选 HTML 文件。");
            }
        } finally {
            closeQuietly(probe);
        }

        String safeName = sanitizeSegmentName(displayName, "index.html");
        if (!TargetValidator.isHtmlFileName(safeName)) {
            safeName = safeName + ".html";
        }
        unmount();
        mode = Mode.SINGLE_CONTENT;
        singleContentUri = uri;
        singleMountedPath = safeName;
        entryRelativePath = safeName;
        activeTitle = displayName;

        String entryUrl = buildVirtualUrl(safeName);
        return new MountInfo(mode, entryUrl, safeName, displayName, uri.toString(), uri);
    }

    synchronized MountInfo mountSingleFile(File file) throws IOException {
        if (file == null) {
            throw new IOException("无效的文件路径。");
        }
        File canonical = file.getCanonicalFile();
        if (!TargetValidator.isHtmlFileName(canonical.getName())) {
            throw new IOException("仅支持打开 .html 或 .htm 格式的本地文件。");
        }
        if (!canonical.isFile() || !canonical.canRead()) {
            throw new IOException("文件不存在或无读取权限。");
        }

        String safeName = sanitizeSegmentName(canonical.getName(), "index.html");
        unmount();
        mode = Mode.SINGLE_FILE;
        singleLocalFile = canonical;
        singleMountedPath = safeName;
        entryRelativePath = safeName;
        activeTitle = canonical.getName();

        String entryUrl = buildVirtualUrl(safeName);
        return new MountInfo(mode, entryUrl, safeName, canonical.getName(), canonical.getPath(), Uri.fromFile(canonical));
    }

    List<String> listRootHtmlCandidates(Uri folderTreeUri) throws IOException {
        if (folderTreeUri == null) {
            throw new IOException("无效的文件夹地址。");
        }
        String rootDocId = DocumentsContract.getTreeDocumentId(folderTreeUri);
        Map<String, DocNode> children = queryChildren(folderTreeUri, rootDocId);
        List<String> htmls = new ArrayList<String>();
        for (DocNode node : children.values()) {
            if (!node.isDirectory && (TargetValidator.isHtmlFileName(node.name) || TargetValidator.isHtmlMime(node.mimeType))) {
                htmls.add(node.name);
            }
        }
        Collections.sort(htmls, String.CASE_INSENSITIVE_ORDER);
        return htmls;
    }

    boolean folderContainsFile(Uri folderTreeUri, String exactName) {
        if (folderTreeUri == null || exactName == null) {
            return false;
        }
        try {
            String rootDocId = DocumentsContract.getTreeDocumentId(folderTreeUri);
            Map<String, DocNode> children = queryChildren(folderTreeUri, rootDocId);
            DocNode node = children.get(exactName);
            return node != null && !node.isDirectory;
        } catch (Exception e) {
            return false;
        }
    }

    String queryTreeDisplayName(Uri folderTreeUri) {
        if (folderTreeUri == null) {
            return "本地目录";
        }
        try {
            String rootDocId = DocumentsContract.getTreeDocumentId(folderTreeUri);
            Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(folderTreeUri, rootDocId);
            String name = queryDisplayName(rootDocUri);
            if (name != null && !name.trim().isEmpty()) {
                return name;
            }
        } catch (Exception ignored) {
        }
        String last = folderTreeUri.getLastPathSegment();
        return (last == null || last.isEmpty()) ? "本地目录" : last;
    }

    synchronized MountInfo mountSafTree(Uri folderTreeUri, String selectedEntryRelativePath) throws IOException {
        if (folderTreeUri == null) {
            throw new IOException("无效的文件夹地址。");
        }
        String rootDocId = DocumentsContract.getTreeDocumentId(folderTreeUri);
        Map<String, DocNode> rootChildren = queryChildren(folderTreeUri, rootDocId);

        String entry = selectedEntryRelativePath;
        if (entry == null || entry.trim().isEmpty()) {
            if (rootChildren.containsKey("index.html") && !rootChildren.get("index.html").isDirectory) {
                entry = "index.html";
            } else if (rootChildren.containsKey("index.htm") && !rootChildren.get("index.htm").isDirectory) {
                entry = "index.htm";
            } else {
                for (DocNode node : rootChildren.values()) {
                    if (!node.isDirectory && TargetValidator.isHtmlFileName(node.name)) {
                        entry = node.name;
                        break;
                    }
                }
            }
        }
        if (entry == null || entry.trim().isEmpty()) {
            throw new IOException("所选文件夹根目录下未找到 .html 或 .htm 文件。");
        }

        List<String> normalized = normalizeAndValidatePath("/" + entry);
        if (normalized == null || normalized.isEmpty()) {
            throw new IOException("无效的入口 HTML 路径。");
        }

        unmount();
        mode = Mode.SAF_TREE;
        treeUri = folderTreeUri;
        treeRootDocId = rootDocId;
        dirCache.put(rootDocId, rootChildren);

        DocNode entryNode = resolveTreeNode(normalized);
        if (entryNode == null || entryNode.isDirectory) {
            unmount();
            throw new IOException("无法在所选目录中读取入口文件：" + entry);
        }

        String relPath = joinPath(normalized);
        entryRelativePath = relPath;
        String folderName = queryTreeDisplayName(folderTreeUri);
        activeTitle = folderName + " / " + entryNode.name;

        String entryUrl = buildVirtualUrl(relPath);
        return new MountInfo(mode, entryUrl, relPath, activeTitle, folderName + "/" + relPath, folderTreeUri);
    }

    /**
     * Computes a lightweight metadata fingerprint for live reload polling.
     */
    String computeLiveReloadFingerprint() {
        Mode currentMode = this.mode;
        if (currentMode == Mode.SINGLE_CONTENT) {
            Uri uri = this.singleContentUri;
            if (uri == null) {
                return null;
            }
            return queryUriFingerprint(uri);
        } else if (currentMode == Mode.SINGLE_FILE) {
            File f = this.singleLocalFile;
            if (f == null || !f.exists()) {
                return null;
            }
            return f.lastModified() + ":" + f.length();
        } else if (currentMode == Mode.SAF_TREE) {
            Uri tUri = this.treeUri;
            String rootId = this.treeRootDocId;
            String entry = this.entryRelativePath;
            if (tUri == null || rootId == null || entry == null) {
                return null;
            }
            try {
                java.util.TreeSet<String> ids=new java.util.TreeSet<>(dirCache.keySet());
                ids.add(rootId);
                StringBuilder sb=new StringBuilder();
                for(String id:ids){
                    sb.append(id).append('|');
                    for(DocNode n:new java.util.TreeMap<>(queryChildren(tUri,id)).values()){
                        sb.append(n.name).append('=').append(n.lastModified).append(':').append(n.size).append(';');
                    }
                }
                return sb.toString();
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    WebResourceResponse intercept(WebResourceRequest request) {
        if (request == null || request.getUrl() == null) {
            return null;
        }
        Uri url = request.getUrl();
        if (!TargetValidator.isVirtualHostUri(url)) {
            return null;
        }

        Mode currentMode = this.mode;
        if (currentMode == Mode.NONE) {
            return errorResponse(404, "Not Found", "No local content mounted.");
        }

        String method = request.getMethod() == null ? "GET" : request.getMethod().toUpperCase(Locale.ROOT);
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            return errorResponse(405, "Method Not Allowed", "Only GET and HEAD are supported.");
        }

        String rawEncodedPath = url.getEncodedPath();
        if (rawEncodedPath == null || rawEncodedPath.isEmpty()) {
            rawEncodedPath = "/";
        }

        List<String> segments = normalizeAndValidatePath(rawEncodedPath);
        if (segments == null) {
            return errorResponse(403, "Forbidden", "Path escapes virtual root.");
        }

        boolean headOnly = "HEAD".equals(method);
        String rangeHeader = getHeaderIgnoreCase(request.getRequestHeaders(), "Range");

        if (currentMode == Mode.SINGLE_CONTENT) {
            String targetPath = segments.isEmpty() ? singleMountedPath : joinPath(segments);
            if (singleMountedPath == null || !singleMountedPath.equals(targetPath)) {
                return errorResponse(404, "Not Found", "Single-file mode only serves the opened HTML.");
            }
            Uri uri = this.singleContentUri;
            if (uri == null) {
                return errorResponse(404, "Not Found", "Unmounted.");
            }
            String contentMime = appContext.getContentResolver().getType(uri);
            return serveContentUri(uri, singleMountedPath, contentMime, -1L, rangeHeader, headOnly);
        }

        if (currentMode == Mode.SINGLE_FILE) {
            String targetPath = segments.isEmpty() ? singleMountedPath : joinPath(segments);
            if (singleMountedPath == null || !singleMountedPath.equals(targetPath)) {
                return errorResponse(404, "Not Found", "Single-file mode only serves the opened HTML.");
            }
            File file = this.singleLocalFile;
            if (file == null || !file.isFile()) {
                return errorResponse(404, "Not Found", "File unavailable.");
            }
            return serveLocalFile(file, rangeHeader, headOnly);
        }

        if (currentMode == Mode.SAF_TREE) {
            List<String> lookup = segments;
            if (lookup.isEmpty()) {
                String fallback = this.entryRelativePath;
                lookup = fallback == null ? null : normalizeAndValidatePath("/" + fallback);
                if (lookup == null || lookup.isEmpty()) {
                    return errorResponse(404, "Not Found", "Missing entry.");
                }
            }
            DocNode node = resolveTreeNode(lookup);
            if (node != null && node.isDirectory) {
                List<String> withIndex = new ArrayList<String>(lookup);
                withIndex.add("index.html");
                node = resolveTreeNode(withIndex);
                if (node == null || node.isDirectory) {
                    List<String> withHtm = new ArrayList<String>(lookup);
                    withHtm.add("index.htm");
                    node = resolveTreeNode(withHtm);
                }
            }
            if (node == null || node.isDirectory) {
                return errorResponse(404, "Not Found", "Resource not found in granted folder.");
            }
            Uri tUri = this.treeUri;
            if (tUri == null) {
                return errorResponse(404, "Not Found", "Folder unmounted.");
            }
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tUri, node.documentId);
            return serveContentUri(docUri, node.name, node.mimeType, node.size, rangeHeader, headOnly);
        }

        return errorResponse(404, "Not Found", "Unsupported mode.");
    }

    private WebResourceResponse serveLocalFile(File file, String rangeHeader, boolean headOnly) {
        String mime = guessMimeType(file.getName(), null);
        String encoding = isTextMime(mime) ? "utf-8" : null;
        long total = file.length();
        try {
            if (rangeHeader != null) {
                ByteRange range = parseByteRange(rangeHeader, total);
                if (range == null) {
                    return rangeNotSatisfiable(total);
                }
                Map<String, String> headers = baseHeaders(mime, range.length);
                headers.put("Content-Range", "bytes " + range.start + "-" + range.end + "/" + total);
                InputStream body;
                if (headOnly) {
                    body = new ByteArrayInputStream(new byte[0]);
                } else {
                    FileInputStream fis = new FileInputStream(file);
                    fis.getChannel().position(range.start);
                    body = new BoundedRangeInputStream(fis, null, range.length);
                }
                return new WebResourceResponse(mime, encoding, 206, "Partial Content", headers, body);
            }

            Map<String, String> headers = baseHeaders(mime, total);
            InputStream body = headOnly ? new ByteArrayInputStream(new byte[0]) : new FileInputStream(file);
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, body);
        } catch (IOException e) {
            return errorResponse(500, "Internal Server Error", "Failed reading file.");
        }
    }

    private WebResourceResponse serveContentUri(
            Uri docUri,
            String displayName,
            String providerMime,
            long knownSize,
            String rangeHeader,
            boolean headOnly) {
        String mime = guessMimeType(displayName, providerMime);
        String encoding = isTextMime(mime) ? "utf-8" : null;
        ContentResolver resolver = appContext.getContentResolver();

        ParcelFileDescriptor pfd = null;
        try {
            pfd = resolver.openFileDescriptor(docUri, "r");
        } catch (Exception ignored) {
            // Some virtual SAF providers only support openInputStream
        }

        if (pfd != null) {
            long total = pfd.getStatSize();
            if (total < 0 && knownSize >= 0) {
                total = knownSize;
            }
            if (total < 0) {
                total = queryContentSize(docUri);
            }

            if (rangeHeader != null && total >= 0) {
                ByteRange range = parseByteRange(rangeHeader, total);
                if (range == null) {
                    closeQuietly(pfd);
                    return rangeNotSatisfiable(total);
                }
                Map<String, String> headers = baseHeaders(mime, range.length);
                headers.put("Content-Range", "bytes " + range.start + "-" + range.end + "/" + total);
                if (headOnly) {
                    closeQuietly(pfd);
                    return new WebResourceResponse(mime, encoding, 206, "Partial Content", headers,
                            new ByteArrayInputStream(new byte[0]));
                }
                try {
                    FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                    fis.getChannel().position(range.start);
                    InputStream bounded = new BoundedRangeInputStream(fis, pfd, range.length);
                    return new WebResourceResponse(mime, encoding, 206, "Partial Content", headers, bounded);
                } catch (IOException seekErr) {
                    // Non-seekable pipe FD: fall back to stream skip
                    closeQuietly(pfd);
                    return serveRangeByStreamSkip(docUri, mime, encoding, total, range, false);
                }
            }

            Map<String, String> headers = baseHeaders(mime, total);
            if (headOnly) {
                closeQuietly(pfd);
                return new WebResourceResponse(mime, encoding, 200, "OK", headers,
                        new ByteArrayInputStream(new byte[0]));
            }
            FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
            InputStream wrapped = new BoundedRangeInputStream(fis, pfd, total >= 0 ? total : Long.MAX_VALUE);
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, wrapped);
        }

        // Fallback via ContentResolver.openInputStream
        long total = knownSize >= 0 ? knownSize : queryContentSize(docUri);
        if (rangeHeader != null && total >= 0) {
            ByteRange range = parseByteRange(rangeHeader, total);
            if (range == null) {
                return rangeNotSatisfiable(total);
            }
            return serveRangeByStreamSkip(docUri, mime, encoding, total, range, headOnly);
        }

        try {
            Map<String, String> headers = baseHeaders(mime, total);
            if (headOnly) {
                return new WebResourceResponse(mime, encoding, 200, "OK", headers,
                        new ByteArrayInputStream(new byte[0]));
            }
            InputStream stream = resolver.openInputStream(docUri);
            if (stream == null) {
                return errorResponse(404, "Not Found", "Unable to open stream.");
            }
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, stream);
        } catch (IOException e) {
            return errorResponse(500, "Internal Server Error", "Unable to stream content.");
        }
    }

    private WebResourceResponse serveRangeByStreamSkip(
            Uri docUri,
            String mime,
            String encoding,
            long total,
            ByteRange range,
            boolean headOnly) {
        Map<String, String> headers = baseHeaders(mime, range.length);
        headers.put("Content-Range", "bytes " + range.start + "-" + range.end + "/" + total);
        if (headOnly) {
            return new WebResourceResponse(mime, encoding, 206, "Partial Content", headers,
                    new ByteArrayInputStream(new byte[0]));
        }
        InputStream stream = null;
        try {
            stream = appContext.getContentResolver().openInputStream(docUri);
            if (stream == null) {
                return errorResponse(404, "Not Found", "Unable to open stream.");
            }
            skipFully(stream, range.start);
            InputStream bounded = new BoundedRangeInputStream(stream, null, range.length);
            return new WebResourceResponse(mime, encoding, 206, "Partial Content", headers, bounded);
        } catch (IOException e) {
            closeQuietly(stream);
            return errorResponse(500, "Internal Server Error", "Range stream error.");
        }
    }

    private static void skipFully(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        byte[] discard = new byte[8192];
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                int read = in.read(discard, 0, (int) Math.min(discard.length, remaining));
                if (read < 0) {
                    throw new IOException("Unexpected EOF during skip");
                }
                remaining -= read;
            }
        }
    }

    private DocNode resolveTreeNode(List<String> segments) {
        Uri tUri = this.treeUri;
        String currentId = this.treeRootDocId;
        if (tUri == null || currentId == null || segments == null || segments.isEmpty()) {
            return null;
        }
        DocNode current = null;
        for (int i = 0; i < segments.size(); i++) {
            String seg = segments.get(i);
            Map<String, DocNode> children = getCachedChildren(tUri, currentId);
            DocNode child = children.get(seg);
            if (child == null) {
                // Retry once without cache in case file was added after initial mount
                try {
                    children = queryChildren(tUri, currentId);
                    dirCache.put(currentId, children);
                    child = children.get(seg);
                } catch (IOException e) {
                    return null;
                }
            }
            if (child == null) {
                return null;
            }
            current = child;
            if (i < segments.size() - 1) {
                if (!child.isDirectory) {
                    return null;
                }
                currentId = child.documentId;
            }
        }
        return current;
    }

    private DocNode resolveTreeNodeUncached(Uri tUri, String rootId, List<String> segments) throws IOException {
        String currentId = rootId;
        DocNode current = null;
        for (int i = 0; i < segments.size(); i++) {
            Map<String, DocNode> children = queryChildren(tUri, currentId);
            DocNode child = children.get(segments.get(i));
            if (child == null) {
                return null;
            }
            current = child;
            if (i < segments.size() - 1) {
                if (!child.isDirectory) {
                    return null;
                }
                currentId = child.documentId;
            }
        }
        return current;
    }

    private Map<String, DocNode> getCachedChildren(Uri tUri, String parentDocId) {
        Map<String, DocNode> cached = dirCache.get(parentDocId);
        if (cached != null) {
            return cached;
        }
        try {
            Map<String, DocNode> loaded = queryChildren(tUri, parentDocId);
            dirCache.put(parentDocId, loaded);
            return loaded;
        } catch (IOException e) {
            return Collections.emptyMap();
        }
    }

    private Map<String, DocNode> queryChildren(Uri folderTreeUri, String parentDocId) throws IOException {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folderTreeUri, parentDocId);
        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        Map<String, DocNode> map = new LinkedHashMap<String, DocNode>();
        Cursor cursor = null;
        try {
            cursor = appContext.getContentResolver().query(childrenUri, projection, null, null, null);
            if (cursor == null) {
                throw new IOException("无法列出所选文件夹内容。");
            }
            int idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int idxName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
            int idxSize = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
            int idxMod = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);

            while (cursor.moveToNext()) {
                String docId = idxId >= 0 ? cursor.getString(idxId) : null;
                String name = idxName >= 0 ? cursor.getString(idxName) : null;
                if (docId == null || name == null || name.isEmpty()) {
                    continue;
                }
                if (name.contains("/") || name.contains("\\") || name.indexOf('\0') >= 0) {
                    continue;
                }
                String mime = idxMime >= 0 ? cursor.getString(idxMime) : null;
                long size = (idxSize >= 0 && !cursor.isNull(idxSize)) ? cursor.getLong(idxSize) : -1L;
                long mod = (idxMod >= 0 && !cursor.isNull(idxMod)) ? cursor.getLong(idxMod) : 0L;
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                map.put(name, new DocNode(docId, name, mime, size, mod, isDir));
            }
        } catch (RuntimeException se) {
            throw new IOException("没有所选目录的读取权限，请重新选择文件夹。", se);
        } finally {
            closeQuietly(cursor);
        }
        return map;
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = appContext.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return cursor.getString(idx);
                }
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(cursor);
        }
        String last = uri.getLastPathSegment();
        if (last != null) {
            int slash = last.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < last.length()) {
                return last.substring(slash + 1);
            }
            int colon = last.lastIndexOf(':');
            if (colon >= 0 && colon + 1 < last.length()) {
                return last.substring(colon + 1);
            }
        }
        return last;
    }

    private long queryContentSize(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = appContext.getContentResolver().query(
                    uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cursor.isNull(idx)) {
                    return cursor.getLong(idx);
                }
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(cursor);
        }
        return -1L;
    }

    private String queryUriFingerprint(Uri uri) {
        Cursor cursor = null;
        try {
            String[] cols = new String[]{
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    OpenableColumns.SIZE
            };
            cursor = appContext.getContentResolver().query(uri, cols, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idxMod = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                int idxSize = cursor.getColumnIndex(OpenableColumns.SIZE);
                long mod = (idxMod >= 0 && !cursor.isNull(idxMod)) ? cursor.getLong(idxMod) : 0L;
                long size = (idxSize >= 0 && !cursor.isNull(idxSize)) ? cursor.getLong(idxSize) : -1L;
                return mod + ":" + size;
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(cursor);
        }
        return null;
    }

    /**
     * Strictly parses and normalizes an encoded URL path against the virtual root.
     * Returns null on any path escape attempt (.. above root, encoded slashes, backslashes, NUL, bad encoding).
     */
    // Cache lexical parsing only. Never retain grants, document IDs or file contents.
    private static final class Parsed {
        final String path;
        final List<String> parts;
        Parsed(String p,List<String> v){ path=p; parts=v; }
    }
    private static volatile Parsed latest;
    static List<String> normalizeAndValidatePath(String path) {
        Parsed hit=latest;
        if(hit!=null && hit.path.equals(path)) return hit.parts;
        List<String> v=parsePath(path);
        if(v==null || path==null) return v;
        v=Collections.unmodifiableList(v);
        if(path.length()<=4096) latest=new Parsed(path,v);
        return v;
    }

    private static List<String> parsePath(String rawEncodedPath) {
        if (rawEncodedPath == null) {
            return Collections.emptyList();
        }
        String lowerRaw = rawEncodedPath.toLowerCase(Locale.ROOT);
        if (rawEncodedPath.indexOf('\\') >= 0
                || rawEncodedPath.indexOf('\0') >= 0
                || lowerRaw.contains("%5c")
                || lowerRaw.contains("%00")) {
            return null;
        }

        String[] rawParts = rawEncodedPath.split("/");
        List<String> stack = new ArrayList<String>();
        for (int i = 0; i < rawParts.length; i++) {
            String rawSeg = rawParts[i];
            if (rawSeg.isEmpty()) {
                continue;
            }
            String lowerSeg = rawSeg.toLowerCase(Locale.ROOT);
            if (lowerSeg.contains("%2f")) {
                return null;
            }
            String decoded = strictPercentDecodeUtf8(rawSeg);
            if (decoded == null) {
                return null;
            }
            if (decoded.indexOf('/') >= 0 || decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0) {
                return null;
            }
            if (".".equals(decoded)) {
                continue;
            }
            if ("..".equals(decoded)) {
                if (stack.isEmpty()) {
                    return null; // Attempted root escape
                }
                stack.remove(stack.size() - 1);
                continue;
            }
            stack.add(decoded);
        }
        return stack;
    }

    private static String strictPercentDecodeUtf8(String input) {
        if (input.indexOf('%')<0) return input;
        byte[] bytes=input.getBytes(StandardCharsets.UTF_8);
        int n=0;
        for(int i=0;i<bytes.length;i++){
            if(bytes[i]!='%'){ bytes[n++]=bytes[i]; continue; }
            if(i+2>=bytes.length) return null;
            int h=Character.digit((char)bytes[++i],16), l=Character.digit((char)bytes[++i],16);
            if(h<0 || l<0) return null;
            bytes[n++]=(byte)(16*h+l);
        }
        try { return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,0,n)).toString(); }
        catch(java.nio.charset.CharacterCodingException invalid){return null;}
    }

    private static String sanitizeSegmentName(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim().replace('/', '_').replace('\\', '_').replace("\0", "");
        if (s.isEmpty() || ".".equals(s) || "..".equals(s)) {
            return fallback;
        }
        return s;
    }

    private static String joinPath(List<String> segments) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.size(); i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(segments.get(i));
        }
        return sb.toString();
    }

    private static String buildVirtualUrl(String relativePath) {
        Uri.Builder b = new Uri.Builder()
                .scheme(TargetValidator.VIRTUAL_SCHEME)
                .authority(TargetValidator.VIRTUAL_HOST);
        String[] parts = relativePath.split("/");
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                b.appendPath(parts[i]);
            }
        }
        return b.build().toString();
    }

    static String guessMimeType(String fileName, String fallbackMime) {
        if (fileName != null) {
            int dot = fileName.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < fileName.length()) {
                String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mapped = EXTRA_MIMES.get(ext);
                if (mapped != null) {
                    return mapped;
                }
                String sys = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (sys != null && !sys.isEmpty()) {
                    return sys;
                }
            }
        }
        if (fallbackMime != null && !fallbackMime.isEmpty()
                && !DocumentsContract.Document.MIME_TYPE_DIR.equals(fallbackMime)) {
            return fallbackMime;
        }
        return "application/octet-stream";
    }

    private static boolean isTextMime(String mime) {
        if (mime == null) {
            return false;
        }
        return mime.startsWith("text/")
                || "application/javascript".equals(mime)
                || "application/json".equals(mime)
                || "application/xml".equals(mime)
                || "application/xhtml+xml".equals(mime)
                || "image/svg+xml".equals(mime);
    }

    private static Map<String, String> baseHeaders(String mime, long contentLength) {
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Content-Type", isTextMime(mime) ? (mime + "; charset=utf-8") : mime);
        headers.put("Accept-Ranges", "bytes");
        headers.put("Cache-Control", "no-store, no-cache, must-revalidate");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Access-Control-Allow-Origin", TargetValidator.VIRTUAL_ORIGIN);
        if (contentLength >= 0) {
            headers.put("Content-Length", String.valueOf(contentLength));
        }
        return headers;
    }

    private static WebResourceResponse rangeNotSatisfiable(long total) {
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Content-Range", "bytes */" + Math.max(0L, total));
        headers.put("Accept-Ranges", "bytes");
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse(
                "text/plain",
                "utf-8",
                416,
                "Range Not Satisfiable",
                headers,
                new ByteArrayInputStream(new byte[0]));
    }

    private static WebResourceResponse errorResponse(int statusCode, String reason, String bodyText) {
        byte[] bytes = bodyText == null ? new byte[0] : bodyText.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Content-Type", "text/plain; charset=utf-8");
        headers.put("Content-Length", String.valueOf(bytes.length));
        headers.put("Cache-Control", "no-store");
        headers.put("X-Content-Type-Options", "nosniff");
        return new WebResourceResponse("text/plain", "utf-8", statusCode, reason, headers, new ByteArrayInputStream(bytes));
    }

    private static String getHeaderIgnoreCase(Map<String, String> headers, String name) {
        if (headers == null || name == null) {
            return null;
        }
        String direct = headers.get(name);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static final class ByteRange {
        final long start;
        final long end;
        final long length;

        ByteRange(long start, long end) {
            this.start = start;
            this.end = end;
            this.length = end - start + 1L;
        }
    }

    private static ByteRange parseByteRange(String header, long total) {
        if (header == null || total <= 0) {
            return null;
        }
        String trimmed = header.trim();
        if (!trimmed.toLowerCase(Locale.ROOT).startsWith("bytes=")) {
            return null;
        }
        String spec = trimmed.substring(6).trim();
        int comma = spec.indexOf(',');
        if (comma >= 0) {
            spec = spec.substring(0, comma).trim();
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        String startStr = spec.substring(0, dash).trim();
        String endStr = spec.substring(dash + 1).trim();
        try {
            long start;
            long end;
            if (startStr.isEmpty()) {
                // Suffix range: bytes=-N
                long suffix = Long.parseLong(endStr);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0L, total - suffix);
                end = total - 1L;
            } else {
                start = Long.parseLong(startStr);
                if (start < 0 || start >= total) {
                    return null;
                }
                if (endStr.isEmpty()) {
                    end = total - 1L;
                } else {
                    end = Long.parseLong(endStr);
                    if (end < start) {
                        return null;
                    }
                    if (end >= total) {
                        end = total - 1L;
                    }
                }
            }
            return new ByteRange(start, end);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final class BoundedRangeInputStream extends InputStream {
        private final InputStream delegate;
        private final ParcelFileDescriptor pfd;
        private long remaining;
        private boolean closed;

        BoundedRangeInputStream(InputStream delegate, ParcelFileDescriptor pfd, long maxBytes) {
            this.delegate = delegate;
            this.pfd = pfd;
            this.remaining = maxBytes;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = delegate.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            try {
                delegate.close();
            } finally {
                if (pfd != null) {
                    try {
                        pfd.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(Cursor c) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
    }

    String editorUrl(){return entryRelativePath==null?null:buildVirtualUrl(entryRelativePath);}
    synchronized InputStream editorStream() throws IOException {
        if(mode==Mode.SINGLE_FILE)return new java.io.FileInputStream(singleLocalFile);
        Uri source=singleContentUri;
        if(mode==Mode.SAF_TREE){
            DocNode n=resolveTreeNode(java.util.Arrays.asList(entryRelativePath.split("/")));
            if(n==null)throw new IOException();
            source=DocumentsContract.buildDocumentUriUsingTree(treeUri,n.documentId);
        }
        if(source==null)throw new IOException();
        return appContext.getContentResolver().openInputStream(source);
    }
}

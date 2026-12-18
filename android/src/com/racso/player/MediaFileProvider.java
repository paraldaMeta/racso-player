package com.racso.player;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * Resource-free private ContentProvider strictly confined to app-internal files/shared/.
 * Used to place captured screenshots on the system clipboard and share handoff artifacts.
 */
public final class MediaFileProvider extends ContentProvider {

    static final String AUTHORITY = "com.racso.player.files";
    private static final String SHARED_SUBDIR = "shared";
    private static final String[] DEFAULT_COLUMNS = {
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE
    };

    static File ensureSharedDir(Context context) {
        File dir = new File(context.getFilesDir(), SHARED_SUBDIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static Uri getUriForSharedFile(Context context, File file) throws IOException {
        File root = ensureSharedDir(context).getCanonicalFile();
        File target = file.getCanonicalFile();
        String rootPath = root.getPath();
        String targetPath = target.getPath();
        if (!targetPath.startsWith(rootPath + File.separator)) {
            throw new SecurityException("File escapes shared directory");
        }
        String rel = targetPath.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendEncodedPath(Uri.encode(rel, "/"))
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveContainedFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) {
            throw new FileNotFoundException("Missing context or uri");
        }
        String path = uri.getPath();
        if (path == null || path.isEmpty()) {
            throw new FileNotFoundException("Empty path");
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.isEmpty() || path.contains("..") || path.contains("\\") || path.indexOf('\0') >= 0) {
            throw new SecurityException("Invalid path");
        }
        try {
            File root = ensureSharedDir(ctx).getCanonicalFile();
            File candidate = new File(root, path).getCanonicalFile();
            if (!candidate.getPath().startsWith(root.getPath() + File.separator)) {
                throw new SecurityException("Path escape denied");
            }
            if (!candidate.isFile()) {
                throw new FileNotFoundException("File not found");
            }
            return candidate;
        } catch (IOException e) {
            throw new FileNotFoundException("Unreadable path");
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File file = resolveContainedFile(uri);
            String[] cols = (projection == null || projection.length == 0) ? DEFAULT_COLUMNS : projection;
            MatrixCursor cursor = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                String c = cols[i];
                if (OpenableColumns.DISPLAY_NAME.equals(c)) {
                    row[i] = file.getName();
                } else if (OpenableColumns.SIZE.equals(c)) {
                    row[i] = file.length();
                } else {
                    row[i] = null;
                }
            }
            cursor.addRow(row);
            return cursor;
        } catch (FileNotFoundException e) {
            return new MatrixCursor(projection==null?DEFAULT_COLUMNS:projection, 0);
        }
    }

    @Override
    public String getType(Uri uri) {
        String path = uri == null ? null : uri.getPath();
        if (path == null) {
            return "application/octet-stream";
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".txt")) {
            return "text/plain";
        }
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        return "application/octet-stream";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.equals("r")) {
            throw new SecurityException("Read-only provider");
        }
        File file = resolveContainedFile(uri);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only");
    }
}

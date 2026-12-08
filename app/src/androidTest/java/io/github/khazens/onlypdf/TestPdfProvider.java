package io.github.khazens.onlypdf;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Read-only provider for the PDFs in testdata/ (packaged as test assets).
 *
 * It runs in the test APK's own process, which has no Kotlin runtime,
 * so it is written in Java.
 */
public class TestPdfProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.khazens.onlypdf.testpdfs";

    public static Uri uri(String name) {
        return Uri.parse("content://" + AUTHORITY + "/" + name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    /** A writable copy: content://AUTHORITY/rw/NAME, like a file picked in the file manager. */
    public static Uri writableUri(String name) {
        return Uri.parse("content://" + AUTHORITY + "/rw/" + name);
    }

    /** Writable, but rejects the "wt" mode and does not truncate for "w", like some cloud providers. */
    public static Uri noTruncateUri(String name) {
        return Uri.parse("content://" + AUTHORITY + "/nowt/" + name);
    }

    /** Read-only and served through a pipe, which can't seek: content://AUTHORITY/pipe/NAME */
    public static Uri pipeUri(String name) {
        return Uri.parse("content://" + AUTHORITY + "/pipe/" + name);
    }

    private static String folder(Uri uri) {
        return uri.getPathSegments().size() == 2 ? uri.getPathSegments().get(0) : "";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        String folder = folder(uri);
        if ("rw".equals(folder) || "nowt".equals(folder)) {
            File file = new File(getContext().getFilesDir(), folder + "/" + name);
            if (!file.exists()) copyAsset(name, file);
            if ("nowt".equals(folder)) {
                if ("wt".equals(mode)) throw new FileNotFoundException("Mode wt is not supported");
                if ("w".equals(mode)) {
                    return ParcelFileDescriptor.open(
                            file, ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE);
                }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
        }
        if ("pipe".equals(folder)) return openPipe(name, mode);
        // Like WhatsApp: files can be read but never written.
        if (mode.contains("w")) throw new SecurityException("Read-only provider");
        File file = new File(getContext().getCacheDir(), name);
        copyAsset(name, file);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private ParcelFileDescriptor openPipe(String name, String mode) throws FileNotFoundException {
        if (mode.contains("w")) throw new SecurityException("Read-only provider");
        final ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        new Thread(() -> {
            try (InputStream in = getContext().getAssets().open(name);
                 OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            } catch (IOException e) {
                // The reader closed the pipe early.
            }
        }).start();
        return pipe[0];
    }

    private void copyAsset(String name, File file) throws FileNotFoundException {
        file.getParentFile().mkdirs();
        try (InputStream in = getContext().getAssets().open(name);
             FileOutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        } catch (IOException e) {
            throw new FileNotFoundException(name);
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME});
        cursor.addRow(new Object[] {uri.getLastPathSegment()});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "application/pdf";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    /** Deleting a writable file resets it to the original test PDF. */
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return new File(getContext().getFilesDir(), folder(uri) + "/" + uri.getLastPathSegment()).delete() ? 1 : 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

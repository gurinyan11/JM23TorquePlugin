package jp.jb23.torqueplugin;

import android.Manifest;
import android.content.Context;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Low-volume durable fuel events. Private journal first, shared CSV mirror second.
 * Direct Android 10 storage and SAF follow JM23TPMS ver11's storage convention.
 * No queued writes at ACC OFF. Never overwrite a mismatching existing export.
 */
final class FuelCsvLogger {
    static final String DIRECTORY = "JM23_LOG/FUEL/";
    private static final String TAG = "JM23FuelCSV";
    private static final Object LOCK = new Object();
    private static final String HEADER = "timestamp,event,detail,result,open_minutes,stop_open_minutes,trip_km,"
            + "calibration_baseline_minutes,operational_baseline_minutes,calibration_count,baseline_set,"
            + "interval_invalid,fill_liters,interval_open_minutes,calibration_total_liters,"
            + "calibration_total_open_minutes,coefficient_l_per_min,tank_liters,last_action\r\n";
    private final Context context;
    private final ContentResolver resolver;

    FuelCsvLogger(Context context) {
        this.context = context.getApplicationContext();
        resolver = this.context.getContentResolver();
    }

    private File journalDir() { return new File(context.getFilesDir(), DIRECTORY); }

    double recoverTankStart(double tankOpen, double odo) {
        synchronized (LOCK) {
            try {
                return TankJournal.findTankStart(journalDir(), tankOpen, odo);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Cannot recover tank distance", e);
                return Double.NaN;
            }
        }
    }

    static void selectFolder(Context context, Uri folder, int flags) {
        if (folder == null || !"com.android.externalstorage.documents".equals(folder.getAuthority())
                || !DocumentsContract.isTreeUri(folder)
                || !"primary:JM23_LOG/FUEL".equals(DocumentsContract.getTreeDocumentId(folder))) {
            throw new IllegalArgumentException("Select or create " + DIRECTORY + " in internal shared storage");
        }
        int grants = flags & (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (grants != (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
            throw new IllegalArgumentException("Read and write access required");
        }
        context.getContentResolver().takePersistableUriPermission(folder, grants);
        if (!context.getSharedPreferences("fuel_csv", Context.MODE_PRIVATE).edit()
                .putString("folder", folder.toString()).commit()) {
            throw new IllegalStateException("Folder preference save failed");
        }
    }

    void event(Object... fields) {
        Date time = new Date();
        synchronized (LOCK) {
            File journal = new File(journalDir(), new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(time) + ".csv");
            StringBuilder row = new StringBuilder(new SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(time));
            for (Object value : fields) {
                row.append(',');
                if (value == null || (value instanceof Double && (Double.isNaN((Double) value) || Double.isInfinite((Double) value)))) continue;
                row.append('"').append(value.toString().replace("\"", "\"\"")).append('"');
            }
            row.append("\r\n");
            try {
                ensureDirectory(journalDir());
                try (RandomAccessFile stream = new RandomAccessFile(journal, "rw")) {
                    FileChannel channel = stream.getChannel();
                    long size = channel.size();
                    channel.position(size);
                    try {
                        writeFully(channel, StandardCharsets.UTF_8.encode((size == 0 ? HEADER : "") + row));
                        channel.force(true);
                    } catch (IOException e) {
                        try { channel.truncate(size); channel.force(true); }
                        catch (IOException rollback) { e.addSuppressed(rollback); }
                        throw e;
                    }
                }
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Private journal failed: " + journal, e);
                return;
            }
            try {
                publish(journal);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Shared mirror unavailable; private journal retained: " + e.getMessage());
            }
        }
    }

    String publishAll() {
        synchronized (LOCK) {
            try {
                checkTarget();
                File[] files = journalDir().listFiles((dir, name) -> name.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.csv"));
                if (files == null) {
                    if (journalDir().exists()) throw new IOException("Cannot list internal journal");
                    return "No fuel events recorded yet. Storage configured.";
                }
                int count = 0;
                for (File file : files) {
                    publish(file);
                    count++;
                }
                return "Exported " + count + " daily file(s) to " + DIRECTORY + "\nInternal journal retained.";
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Export failed", e);
                return "Export failed: " + e.getMessage() + "\nInternal journal retained.";
            }
        }
    }

    private Uri checkTarget() throws IOException {
        if (Build.VERSION.SDK_INT <= 29) {
            if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) throw new IOException("Storage permission required");
            if (Build.VERSION.SDK_INT == 29 && !Environment.isExternalStorageLegacy())
                throw new IOException("Legacy storage unavailable");
            return null;
        }
        String folder = context.getSharedPreferences("fuel_csv", Context.MODE_PRIVATE).getString("folder", null);
        if (folder == null) throw new IOException("Select " + DIRECTORY + " in Settings");
        return Uri.parse(folder);
    }

    private void publish(File journal) throws IOException {
        Uri folder = checkTarget();
        try (RandomAccessFile source = new RandomAccessFile(journal, "r")) {
            if (folder == null) {
                File dir = new File(Environment.getExternalStorageDirectory(), DIRECTORY);
                ensureDirectory(dir);
                try (RandomAccessFile target = new RandomAccessFile(new File(dir, journal.getName()), "rw")) {
                    mirror(source.getChannel(), target.getChannel());
                }
            } else {
                Uri file = dailyFile(folder, journal.getName());
                ParcelFileDescriptor fd = resolver.openFileDescriptor(file, "rw");
                if (fd == null) throw new IOException("Cannot open " + journal.getName());
                // The provider's rw descriptor is readable and writable. Use separate
                // streams from duplicated descriptors for prefix validation and append.
                try (ParcelFileDescriptor owned = fd;
                     ParcelFileDescriptor.AutoCloseInputStream in =
                             new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(owned.getFileDescriptor()));
                     ParcelFileDescriptor.AutoCloseOutputStream out =
                             new ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(owned.getFileDescriptor()))) {
                    mirror(source.getChannel(), in.getChannel(), out.getChannel());
                }
            }
        }
    }

    private Uri dailyFile(Uri folder, String name) throws IOException {
        String treeId = DocumentsContract.getTreeDocumentId(folder);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, treeId);
        try (Cursor rows = resolver.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (rows == null) throw new IOException("Cannot list log folder");
            while (rows.moveToNext()) {
                if (name.equals(rows.getString(1)))
                    return DocumentsContract.buildDocumentUriUsingTree(folder, rows.getString(0));
            }
        }
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(folder, treeId);
        Uri file = DocumentsContract.createDocument(resolver, parent, "text/csv", name);
        if (file == null) throw new IOException("Cannot create " + name);
        return file;
    }

    private static void ensureDirectory(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IOException("Cannot create " + dir);
    }

    private static void mirror(FileChannel source, FileChannel target) throws IOException {
        mirror(source, target, target);
    }

    private static void mirror(FileChannel source, FileChannel read, FileChannel write) throws IOException {
        long size = read.size(), total = source.size();
        if (size > total) throw new IOException("Existing CSV differs; move it before exporting");
        ByteBuffer a = ByteBuffer.allocate(8192), b = ByteBuffer.allocate(8192);
        source.position(0);
        read.position(0);
        long remaining = size;
        while (remaining > 0) {
            int n = (int) Math.min(a.capacity(), remaining);
            a.clear(); b.clear(); a.limit(n); b.limit(n);
            readFully(source, a); readFully(read, b);
            a.flip(); b.flip();
            if (!a.equals(b)) throw new IOException("Existing CSV differs; move it before exporting");
            remaining -= n;
        }
        write.position(size);
        source.position(size);
        try {
            a.clear();
            while (source.read(a) > 0) {
                a.flip(); writeFully(write, a); a.clear();
            }
            write.force(true);
        } catch (IOException e) {
            try { write.truncate(size); write.force(true); }
            catch (IOException rollback) { e.addSuppressed(rollback); }
            throw e;
        }
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) <= 0) throw new IOException("Incomplete prefix read");
        }
    }

    private static void writeFully(FileChannel channel, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            if (channel.write(buffer) <= 0) throw new IOException("Incomplete CSV write");
        }
    }
}

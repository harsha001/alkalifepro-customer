package android.print;

import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import java.io.File;

/**
 * Writes a WebView's print output straight to a PDF file (links preserved).
 * Lives in android.print because the layout/write callbacks have
 * package-private constructors.
 */
public class PdfPrint {
    public interface Callback {
        void onSuccess(File file);
        void onFailure(String reason);
    }

    private final PrintAttributes attrs;

    public PdfPrint(PrintAttributes attrs) { this.attrs = attrs; }

    public void print(final PrintDocumentAdapter adapter, final File out, final Callback cb) {
        adapter.onStart();
        adapter.onLayout(null, attrs, null, new PrintDocumentAdapter.LayoutResultCallback() {
            @Override
            public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                try {
                    final ParcelFileDescriptor pfd = ParcelFileDescriptor.open(out,
                        ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE);
                    adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, pfd, new CancellationSignal(),
                        new PrintDocumentAdapter.WriteResultCallback() {
                            @Override
                            public void onWriteFinished(PageRange[] pages) {
                                try { pfd.close(); } catch (Exception ignored) {}
                                try { adapter.onFinish(); } catch (Exception ignored) {}
                                cb.onSuccess(out);
                            }
                            @Override
                            public void onWriteFailed(CharSequence error) {
                                try { pfd.close(); } catch (Exception ignored) {}
                                cb.onFailure(String.valueOf(error));
                            }
                        });
                } catch (Throwable t) { cb.onFailure(t.toString()); }
            }
            @Override
            public void onLayoutFailed(CharSequence error) { cb.onFailure(String.valueOf(error)); }
        }, null);
    }
}

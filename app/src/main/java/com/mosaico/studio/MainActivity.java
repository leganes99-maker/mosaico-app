package com.mosaico.studio;

import android.content.ContentValues;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;
import java.io.*;
import java.util.*;

public class MainActivity extends AppCompatActivity {
    private ImageView imgPreview;
    private TextView txtEstado, txtDetalle;
    private SeekBar seekDetalle;
    private Button btnGenerar, btnFoto, btnCarpeta;
    private Uri uriFoto = null, uriCarpeta = null;
    private boolean ocupado = false;

    private final ActivityResultLauncher<String[]> selFoto = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) {
                try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
                uriFoto = uri;
                imgPreview.setImageURI(null);
                imgPreview.setImageURI(uri);
                txtEstado.setText("Foto principal lista. Puedes cambiarla cuando quieras.");
            }
        });

    private final ActivityResultLauncher<Uri> selCarpeta = registerForActivityResult(
        new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri != null) {
                try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
                uriCarpeta = uri;
                txtEstado.setText("Carpeta de piezas lista.");
            }
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        imgPreview = findViewById(R.id.imgPreview);
        txtEstado = findViewById(R.id.txtEstado);
        txtDetalle = findViewById(R.id.txtDetalle);
        seekDetalle = findViewById(R.id.seekDetalle);
        btnGenerar = findViewById(R.id.btnGenerar);
        btnFoto = findViewById(R.id.btnFoto);
        btnCarpeta = findViewById(R.id.btnCarpeta);

        seekDetalle.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { txtDetalle.setText("Detalle: " + (50 + p) + " cols"); }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });

        btnFoto.setOnClickListener(v -> { if (!ocupado) selFoto.launch(new String[]{"image/*"}); });
        btnCarpeta.setOnClickListener(v -> { if (!ocupado) selCarpeta.launch(null); });
        btnGenerar.setOnClickListener(v -> iniciar());
    }

    private void iniciar() {
        if (ocupado) return;
        if (uriFoto == null || uriCarpeta == null) {
            txtEstado.setText("¡Elige primero la Foto Principal y la Carpeta de Piezas!");
            return;
        }
        ocupado = true;
        btnGenerar.setEnabled(false);
        btnFoto.setEnabled(false);
        btnCarpeta.setEnabled(false);
        int cols = 50 + seekDetalle.getProgress();
        txtEstado.setText("Procesando en Ultra HD... Espera.");
        new Thread(() -> generar(cols)).start();
    }

    private void finUI(String msg, Bitmap prev) {
        runOnUiThread(() -> {
            if (prev != null) imgPreview.setImageBitmap(prev);
            txtEstado.setText(msg);
            ocupado = false;
            btnGenerar.setEnabled(true);
            btnFoto.setEnabled(true);
            btnCarpeta.setEnabled(true);
        });
    }

    private void generar(int cols) {
        try {
            int tam = cols >= 120 ? 72 : 96;
            DocumentFile dir = DocumentFile.fromTreeUri(this, uriCarpeta);
            List<Bitmap> piezas = new ArrayList<>();
            List<int[]> colores = new ArrayList<>();

            if (dir != null) {
                for (DocumentFile f : dir.listFiles()) {
                    if (f.isFile() && f.getType() != null && f.getType().startsWith("image/")) {
                        try (InputStream is = getContentResolver().openInputStream(f.getUri())) {
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inSampleSize = 2;
                            Bitmap raw = BitmapFactory.decodeStream(is, null, o);
                            if (raw != null) {
                                int lado = Math.min(raw.getWidth(), raw.getHeight());
                                Bitmap crop = Bitmap.createBitmap(raw, (raw.getWidth()-lado)/2, (raw.getHeight()-lado)/2, lado, lado);
                                Bitmap esc = Bitmap.createScaledBitmap(crop, tam, tam, true);
                                if (crop != raw) crop.recycle();
                                raw.recycle();
                                piezas.add(esc);
                                colores.add(mediaRGB(esc));
                                if (piezas.size() >= 350) break;
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }

            if (piezas.isEmpty()) { finUI("Carpeta sin imágenes válidas.", null); return; }

            runOnUiThread(() -> txtEstado.setText("Armando mosaico (" + cols + " cols)..."));
            Bitmap orig;
            try (InputStream is = getContentResolver().openInputStream(uriFoto)) { orig = BitmapFactory.decodeStream(is); }
            int filas = Math.max(1, (int) (cols * ((float) orig.getHeight() / orig.getWidth())));
            Bitmap peq = Bitmap.createScaledBitmap(orig, cols, filas, true);
            orig.recycle();

            Bitmap lienzo = Bitmap.createBitmap(cols * tam, filas * tam, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(lienzo);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            int[][] grid = new int[filas][cols];
            for (int[] row : grid) Arrays.fill(row, -1);
            Random rnd = new Random();

            for (int y = 0; y < filas; y++) {
                for (int x = 0; x < cols; x++) {
                    int px = peq.getPixel(x, y);
                    int rO = Color.red(px), gO = Color.green(px), bO = Color.blue(px);
                    List<int[]> dists = new ArrayList<>();
                    for (int i = 0; i < colores.size(); i++) {
                        int[] c = colores.get(i);
                        double d = Math.sqrt(Math.pow(c[0]-rO,2) + Math.pow(c[1]-gO,2) + Math.pow(c[2]-bO,2));
                        dists.add(new int[]{(int)(d * 100), i});
                    }
                    dists.sort(Comparator.comparingInt(a -> a[0]));
                    int minD = dists.get(0)[0];
                    List<Integer> cands = new ArrayList<>();
                    for (int[] it : dists) {
                        if (it[0] <= minD + 4500 && cands.size() < 12) {
                            int idx = it[1];
                            boolean cerca = false;
                            for (int dy = -2; dy <= 0; dy++) {
                                for (int dx = -2; dx <= 2; dx++) {
                                    int ny = y + dy, nx = x + dx;
                                    if (ny >= 0 && nx >= 0 && nx < cols && grid[ny][nx] == idx) { cerca = true; break; }
                                }
                            }
                            if (!cerca) cands.add(idx);
                        }
                    }
                    if (cands.isEmpty()) cands.add(dists.get(0)[1]);
                    int elegido = cands.get(rnd.nextInt(Math.min(5, cands.size())));
                    grid[y][x] = elegido;
                    paint.setColorFilter(new PorterDuffColorFilter(Color.argb(110, rO, gO, bO), PorterDuff.Mode.SRC_ATOP));
                    canvas.drawBitmap(piezas.get(elegido), x * tam, y * tam, paint);
                }
            }

            peq.recycle();
            for (Bitmap p : piezas) p.recycle();

            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "Mosaico_UHD_" + System.currentTimeMillis() + ".jpg");
                        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Mosaicos");
            }
            Uri outUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);

            try (OutputStream os = getContentResolver().openOutputStream(outUri)) { lienzo.compress(Bitmap.CompressFormat.JPEG, 95, os); }

            float esc = Math.min(1f, 1400f / Math.max(lienzo.getWidth(), lienzo.getHeight()));
            Bitmap prev = Bitmap.createScaledBitmap(lienzo, Math.max(1, (int)(lienzo.getWidth() * esc)), Math.max(1, (int)(lienzo.getHeight() * esc)), true);
            lienzo.recycle();
            finUI("¡Guardado en Galería! Elige otra foto o crea otro.", prev);
        } catch (Throwable e) {
            finUI("Error: " + e.getMessage(), null);
        }
    }

    private int[] mediaRGB(Bitmap bmp) {
        long r = 0, g = 0, b = 0;
        int w = bmp.getWidth(), h = bmp.getHeight();
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int p = bmp.getPixel(x, y);
                r += Color.red(p); g += Color.green(p); b += Color.blue(p);
            }
        }
        int tot = (w / 2) * (h / 2);
        return new int[]{(int)(r / tot), (int)(g / tot), (int)(b / tot)};
    }
}

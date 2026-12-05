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
    private Uri uriFotoPrincipal = null;
    private Uri uriCarpetaPiezas = null;
    private boolean procesando = false;

    private final ActivityResultLauncher<String[]> selectorFoto = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
                uriFotoPrincipal = uri;
                imgPreview.setImageURI(null);
                imgPreview.setImageURI(uri);
                txtEstado.setText("Foto principal lista. Puedes cambiarla cuando quieras.");
            }
        });

    private final ActivityResultLauncher<Uri> selectorCarpeta = registerForActivityResult(
        new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
                uriCarpetaPiezas = uri;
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

        btnFoto.setOnClickListener(v -> { if (!procesando) selectorFoto.launch(new String[]{"image/*"}); });
        btnCarpeta.setOnClickListener(v -> { if (!procesando) selectorCarpeta.launch(null); });
        btnGenerar.setOnClickListener(v -> iniciarProceso());
    }

    private void iniciarProceso() {
        if (procesando) return;
        if (uriFotoPrincipal == null || uriCarpetaPiezas == null) {
            txtEstado.setText("¡Elige primero la Foto Principal y la Carpeta de Piezas!");
            return;
        }
        procesando = true;
        btnGenerar.setEnabled(false);
        btnFoto.setEnabled(false);
        btnCarpeta.setEnabled(false);
        int columnas = 50 + seekDetalle.getProgress();
        txtEstado.setText("Analizando fotos en alta definición... Espera.");
        new Thread(() -> procesarMosaico(columnas)).start();
    }

    private void finalizarUI(String mensaje, Bitmap previewSegura) {
        runOnUiThread(() -> {
            if (previewSegura != null) {
                imgPreview.setImageBitmap(previewSegura);
            }
            txtEstado.setText(mensaje);
            procesando = false;
            btnGenerar.setEnabled(true);
            btnFoto.setEnabled(true);
            btnCarpeta.setEnabled(true);
        });
    }

    private void procesarMosaico(int columnas) {
        try {
            int tamPieza = columnas >= 120 ? 72 : 96;
            DocumentFile dir = DocumentFile.fromTreeUri(this, uriCarpetaPiezas);
            List<Bitmap> piezas = new ArrayList<>();
            List<int[]> colores = new ArrayList<>();

            if (dir != null) {
                for (DocumentFile f : dir.listFiles()) {
                    if (f.isFile() && f.getType() != null && f.getType().startsWith("image/")) {
                        try (InputStream is = getContentResolver().openInputStream(f.getUri())) {
                            BitmapFactory.Options opts = new BitmapFactory.Options();
                            opts.inSampleSize = 2;
                            Bitmap raw = BitmapFactory.decodeStream(is, null, opts);
                            if (raw != null) {
                                int lado = Math.min(raw.getWidth(), raw.getHeight());
                                Bitmap crop = Bitmap.createBitmap(raw, (raw.getWidth()-lado)/2, (raw.getHeight()-lado)/2, lado, lado);
                                Bitmap esc = Bitmap.createScaledBitmap(crop, tamPieza, tamPieza, true);
                                if (crop != raw) crop.recycle();
                                raw.recycle();
                                piezas.add(esc);
                                colores.add(colorMedio(esc));
                                if (piezas.size() >= 350) break;
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }

            if (piezas.isEmpty()) {
                finalizarUI("No hay imágenes válidas en esa carpeta.", null);
                return;
            }

            runOnUiThread(() -> txtEstado.setText("Ensamblando Ultra HD (" + columnas + " cols)..."));
            Bitmap baseOrig;
            try (InputStream is = getContentResolver().openInputStream(uriFotoPrincipal)) {
                baseOrig = BitmapFactory.decodeStream(is);
            }
            int filas = Math.max(1, (int) (columnas * ((float) baseOrig.getHeight() / baseOrig.getWidth())));
            Bitmap basePeq = Bitmap.createScaledBitmap(baseOrig, columnas, filas, true);
            baseOrig.recycle();

            Bitmap lienzo = Bitmap.createBitmap(columnas * tamPieza, filas * tamPieza, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(lienzo);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            int[][] grid = new int[filas][columnas];
            for (int[] row : grid) Arrays.fill(row, -1);
            Random rnd = new Random();

            for (int y = 0; y < filas; y++) {
                for (int x = 0; x < columnas; x++) {
                    int pxObj = basePeq.getPixel(x, y);
                    int rO = Color.red(pxObj), gO = Color.green(pxObj), bO = Color.blue(pxObj);

                    List<int[]> dists = new ArrayList<>();
                    for (int i = 0; i < colores.size(); i++) {
                        int[] c = colores.get(i);
                        double d = Math.sqrt(Math.pow(c[0]-rO,2) + Math.pow(c[1]-gO,2) + Math.pow(c[2]-bO,2));
                        dists.add(new int[]{(int)(d * 100), i});
                    }
                    dists.sort(Comparator.comparingInt(a -> a[0]));
                    int minD = dists.get(0)[0];
                    List<Integer> cands = new ArrayList<>();
                    for (int[] item : dists) {
                        if (item[0] <= minD + 4500 && cands.size() < 12) {
                            int idx = item[1];
                            boolean cerca = false;
                            for (int dy = -2; dy <= 0; dy++) {
                                for (int dx = -2; dx <= 2; dx++) {
                                    int ny = y + dy, nx = x + dx;
                                    if (ny >= 0 && nx >= 0 && nx < columnas && grid[ny][nx] == idx) {
                                        cerca = true;
                                        break;
                                    }
                                }
                            }
                            if (!cerca) cands.add(idx);
                        }
                    }
                    if (cands.isEmpty()) cands.add(dists.get(0)[1]);
                    int elegido = cands.get(rnd.nextInt(Math.min(5, cands.size())));
                    grid[y][x] = elegido;

                    paint.setColorFilter(new PorterDuffColorFilter(Color.argb(72, rO, gO, bO), PorterDuff.Mode.SRC_ATOP));
                    canvas.drawBitmap(piezas.get(elegido), x * tamPieza, y * tamPieza, paint);
                }
            }

            basePeq.recycle();
            for (Bitmap p : piezas) p.recycle();

            String nombre = "Mosaico_UHD_" + System.currentTimeMillis() + ".jpg";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, nombre);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Mosaicos");
            Uri outUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            try (OutputStream os = getContentResolver().openOutputStream(outUri)) {
                lienzo.compress(Bitmap.CompressFormat.JPEG, 95, os);
            }

            int maxPrev = 1400;
            float escPrev = Math.min(1f, (float) maxPrev / Math.max(lienzo.getWidth(), lienzo.getHeight()));
            Bitmap preview = Bitmap.createScaledBitmap(lienzo,


cat << 'EOF' >> app/src/main/java/com/mosaico/studio/MainActivity.java
                Math.max(1, (int)(lienzo.getWidth() * escPrev)),
                Math.max(1, (int)(lienzo.getHeight() * escPrev)), true);
            lienzo.recycle();

            finalizarUI("¡Guardado en Galería! Elige otra foto o crea otro.", preview);
        } catch (Throwable e) {
            finalizarUI("Error: " + e.getMessage(), null);
        }
    }

    private int[] colorMedio(Bitmap bmp) {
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

package app.nonstop.home;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** The pictures of films and apps, in the size in which the page shows them. All of this takes time. */
final class Pictures {
    private static final int LARGEST_FILE = 16 << 20; // 16 MB
    private static final long AN_HOUR = 60 * 60 * 1000;

    private final Context context;
    private final File folder;

    Pictures(Context context) {
        this.context = context;
        this.folder = new File(context.getCacheDir(), "films");
    }

    /**
     * A film's picture, or null if there's none. The small copy stays on the TV, so the page is complete at
     * once the next time.
     */
    Bitmap ofFilm(String link, int width, int height) {
        if (link == null) {
            return null;
        }
        File file = new File(folder, name(link));
        Bitmap known = BitmapFactory.decodeFile(file.getPath());
        if (known != null) {
            return known;
        }
        try {
            Bitmap scaled = ImageDecoder.decodeBitmap(ImageDecoder.createSource(load(link)), (decoder, info, source) -> {
                int fullWidth = info.getSize().getWidth();
                int fullHeight = info.getSize().getHeight();
                if (fullWidth > 5 * fullHeight || fullHeight > 5 * fullWidth) {
                    throw new IllegalArgumentException("too narrow");
                }
                float scale = Math.max((float) width / fullWidth, (float) height / fullHeight);
                decoder.setTargetSize(Math.max(width, Math.round(fullWidth * scale)),
                        Math.max(height, Math.round(fullHeight * scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            // Android 10 leaves a part of the picture empty if the decoder crops it, too. The faces on a
            // poster are in its upper half, so more is cut off at the bottom.
            Bitmap picture = Bitmap.createBitmap(scaled, (scaled.getWidth() - width) / 2,
                    (scaled.getHeight() - height) / 3, width, height);
            keep(picture, file);
            return picture;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.w("NonstopHome", "No picture for a film: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private ByteBuffer load(String link) throws IOException {
        Uri uri = Uri.parse(link);
        String kind = String.valueOf(uri.getScheme());
        InputStream input;
        if (kind.equals("content") || kind.equals("android.resource")) {
            input = context.getContentResolver().openInputStream(uri);
        } else if (kind.equals("https") || kind.equals("http")) {
            // Android only lets apps use encrypted connections, so "http" can only work this way.
            URLConnection connection = new URL(link.replaceFirst("^http:", "https:")).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            input = connection.getInputStream();
        } else {
            throw new IOException("unknown kind of link");
        }
        try (InputStream in = input) {
            ByteArrayOutputStream all = new ByteArrayOutputStream(1 << 18);
            byte[] part = new byte[1 << 14];
            for (int n = in.read(part); n >= 0; n = in.read(part)) {
                all.write(part, 0, n);
                if (all.size() > LARGEST_FILE) {
                    throw new IOException("too large");
                }
            }
            return ByteBuffer.wrap(all.toByteArray());
        }
    }

    private void keep(Bitmap picture, File file) throws IOException {
        folder.mkdirs();
        File part = File.createTempFile("new", null, folder);
        try (OutputStream out = new FileOutputStream(part)) {
            picture.compress(Bitmap.CompressFormat.JPEG, 92, out);
        }
        if (!part.renameTo(file)) {
            part.delete();
        }
    }

    /** Deletes the pictures of all other films, but not the ones that are only just being loaded. */
    void keepOnly(Collection<String> links) {
        Set<String> names = new HashSet<>();
        for (String link : links) {
            names.add(name(link));
        }
        File[] files = folder.listFiles();
        for (File file : files == null ? new File[0] : files) {
            if (!names.contains(file.getName()) && System.currentTimeMillis() - file.lastModified() > AN_HOUR) {
                file.delete();
            }
        }
    }

    private static String name(String link) {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(link.getBytes(StandardCharsets.UTF_8));
            return new BigInteger(1, sum).toString(36);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e); // every Android has it
        }
    }

    /** The picture that an app brings along for TVs. If it has none, its icon. Null if that can't be drawn. */
    static Bitmap ofApp(ActivityInfo app, PackageManager packages, int width, int height) {
        try {
            return draw(app, packages, width, height);
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w("NonstopHome", "No picture for " + app.packageName + ": " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static Bitmap draw(ActivityInfo app, PackageManager packages, int width, int height) {
        Bitmap picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        Drawable banner = app.loadBanner(packages);
        if (banner != null && banner.getIntrinsicWidth() > 1.4 * banner.getIntrinsicHeight()) {
            float scale = Math.max((float) width / banner.getIntrinsicWidth(), (float) height / banner.getIntrinsicHeight());
            draw(banner, canvas, banner.getIntrinsicWidth() * scale, banner.getIntrinsicHeight() * scale);
        } else {
            canvas.drawColor(0xff26262f);
            Drawable icon = banner != null ? banner : app.loadIcon(packages);
            draw(icon, canvas, height * 0.66f, height * 0.66f);
        }
        return picture;
    }

    private static void draw(Drawable drawable, Canvas canvas, float width, float height) {
        int left = Math.round((canvas.getWidth() - width) / 2);
        int top = Math.round((canvas.getHeight() - height) / 2);
        drawable.setBounds(left, top, left + Math.round(width), top + Math.round(height));
        drawable.draw(canvas);
    }

    /** A film's picture as the page's background: far out of focus, and dark enough for white text. */
    static Bitmap asBackdrop(Bitmap picture) {
        int width = 240;
        int height = 135;
        int[] colors = new int[width * height];
        Bitmap.createScaledBitmap(picture, width, height, true).getPixels(colors, 0, width, 0, 0, width, height);
        float[][] parts = new float[3][colors.length];
        for (int i = 0; i < colors.length; i++) {
            for (int part = 0; part < 3; part++) {
                parts[part][i] = colors[i] >> 16 - 8 * part & 255;
            }
        }
        for (float[] part : parts) {
            for (int i = 0; i < 3; i++) { // three times is almost as smooth as a real lens
                blur(part, width, height, 9);
            }
        }
        return shaded(parts, width, height);
    }

    /** Replaces every value by the average of its neighbours, first in its line and then in its column. */
    private static void blur(float[] values, int width, int height, int reach) {
        float[] line = new float[Math.max(width, height)];
        for (int y = 0; y < height; y++) {
            blurLine(values, y * width, 1, width, reach, line);
        }
        for (int x = 0; x < width; x++) {
            blurLine(values, x, width, height, reach, line);
        }
    }

    private static void blurLine(float[] values, int start, int step, int count, int reach, float[] line) {
        for (int i = 0; i < count; i++) {
            line[i] = values[start + i * step];
        }
        float sum = 0;
        for (int i = -reach; i <= reach; i++) {
            sum += line[Math.min(Math.max(i, 0), count - 1)];
        }
        for (int i = 0; i < count; i++) {
            values[start + i * step] = sum / (2 * reach + 1);
            sum += line[Math.min(i + reach + 1, count - 1)] - line[Math.max(i - reach, 0)];
        }
    }

    /** Darker at the top left, where the time is, and almost black at the bottom. */
    private static Bitmap shaded(float[][] parts, int width, int height) {
        int[] colors = new int[width * height];
        Random random = new Random(1);
        for (int y = 0; y < height; y++) {
            float down = (float) y / (height - 1);
            float fromTop = down < 0.45f ? 0.62f - 0.04f * down / 0.45f
                    : down < 0.82f ? 0.58f + 0.32f * (down - 0.45f) / 0.37f : 0.9f + 0.1f * (down - 0.82f) / 0.18f;
            for (int x = 0; x < width; x++) {
                float across = (float) x / (width - 1);
                float light = (1 - fromTop) * (1 - 0.55f * Math.max(0, 1 - across / 0.6f));
                int i = y * width + x;
                float grey = 0.21f * parts[0][i] + 0.72f * parts[1][i] + 0.07f * parts[2][i];
                float noise = random.nextFloat(); // hides the steps between two very similar dark colors
                int color = 0xff;
                for (int part = 0; part < 3; part++) {
                    float strong = Math.max(0, grey + 1.25f * (parts[part][i] - grey));
                    float back = part == 2 ? 10 : 6;
                    color = color << 8 | Math.min(255, (int) (strong * light + back * (1 - light) + noise));
                }
                colors[i] = color;
            }
        }
        return Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888);
    }

    /** The background while there's no film. */
    static Bitmap quietBackdrop() {
        int width = 240;
        int height = 135;
        float[][] parts = new float[3][width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double left = Math.exp(-(Math.pow(x - 70, 2) / 9000 + Math.pow(y - 20, 2) / 3600));
                double right = Math.exp(-(Math.pow(x - 200, 2) / 5200 + Math.pow(y - 60, 2) / 4200));
                int i = y * width + x;
                parts[0][i] = (float) (24 + 96 * left + 14 * right);
                parts[1][i] = (float) (22 + 66 * left + 74 * right);
                parts[2][i] = (float) (48 + 200 * left + 92 * right);
            }
        }
        return shaded(parts, width, height);
    }
}

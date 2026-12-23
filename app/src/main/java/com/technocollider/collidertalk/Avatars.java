package com.technocollider.collidertalk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Shader;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Profile picture and avatar files. Same file layout as the Windows client. */
public class Avatars {

    public static File profileFile(Context ctx) {
        return new File(ctx.getFilesDir(), "profile.png");
    }

    public static boolean hasProfile(Context ctx) {
        return profileFile(ctx).exists();
    }

    public static File avatarsDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "avatars");
        if (!d.exists()) {
            d.mkdirs();
        }
        return d;
    }

    public static File avatarFile(Context ctx, String username) {
        return new File(avatarsDir(ctx), safeName(username) + ".jpg");
    }

    public static String safeName(String name) {
        if (name == null) {
            return "user";
        }
        StringBuilder sb = new StringBuilder();
        String s = name.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < s.length() && sb.length() < 64; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.length() == 0 ? "user" : sb.toString();
    }

    public static Bitmap decodeFile(String path) {
        try {
            return BitmapFactory.decodeFile(path);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Decodes an image from a stream, scaled down so big photos do not use too much memory. */
    public static Bitmap decodeSampled(Context ctx, android.net.Uri uri, int maxSize) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                return null;
            }
            BitmapFactory.decodeStream(in, null, bounds);
            in.close();
            int sample = 1;
            int big = Math.max(bounds.outWidth, bounds.outHeight);
            while (big / (sample * 2) >= maxSize) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            InputStream in2 = ctx.getContentResolver().openInputStream(uri);
            if (in2 == null) {
                return null;
            }
            Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
            in2.close();
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Saves the picked picture as 256x256 profile.png, like the Windows Preferences page. */
    public static boolean saveProfile(Context ctx, Bitmap source) {
        if (source == null) {
            return false;
        }
        try {
            Bitmap scaled = Bitmap.createScaledBitmap(source, 256, 256, true);
            OutputStream out = new FileOutputStream(profileFile(ctx));
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void removeProfile(Context ctx) {
        File f = profileFile(ctx);
        if (f.exists()) {
            f.delete();
        }
    }

    public static boolean saveAvatar(Context ctx, String username, byte[] data) {
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bmp == null) {
                return false;
            }
            OutputStream out = new FileOutputStream(avatarFile(ctx, username));
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
            out.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Round avatar drawable from a bitmap. */
    public static ShapeDrawable circle(Bitmap bmp, int sizePx) {
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true);
        BitmapShader shader = new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        ShapeDrawable d = new ShapeDrawable(new OvalShape());
        d.getPaint().setShader(shader);
        d.setIntrinsicWidth(sizePx);
        d.setIntrinsicHeight(sizePx);
        return d;
    }
}

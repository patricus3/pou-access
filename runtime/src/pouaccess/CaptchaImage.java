package pouaccess;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.AttributeSet;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The account sign-up's CAPTCHA picture (the patch puts this class in the dialog's layout in place
 * of its ImageView). Pou's server only offers a picture of letters, so this adds a button that
 * shares the picture with an app of the player's choice (Be My AI, Lookout, Google Lens, a friend),
 * which reads it to them; they then type the letters themselves. Nothing here reads the picture.
 */
public class CaptchaImage extends ImageView {
    static final String FILE = "captcha.png";
    private Button share;

    public CaptchaImage(Context c, AttributeSet a) {
        super(c, a);
        setContentDescription(T.tr("CAPTCHA picture of letters. Use the Share button below to have another app read it."));
        setFocusable(true);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (share != null || !(getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) getParent();
        share = new Button(getContext());
        share.setText(T.tr("Share the CAPTCHA picture to have it read"));
        share.setAllCaps(false);
        share.setOnClickListener(v -> share());
        for (int i = 0; i < parent.getChildCount(); i++) { // the letters field, in the game's language
            if (parent.getChildAt(i) instanceof android.widget.EditText)
                ((android.widget.EditText) parent.getChildAt(i)).setHint(T.tr("Letters from the CAPTCHA image"));
        }
        parent.addView(share, parent.indexOfChild(this) + 1,
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void share() {
        Context c = getContext();
        try {
            Drawable d = getDrawable();
            if (!(d instanceof BitmapDrawable) || ((BitmapDrawable) d).getBitmap() == null) {
                Toast.makeText(c, T.tr("The picture hasn't loaded yet."), Toast.LENGTH_SHORT).show();
                return;
            }
            Bitmap bm = ((BitmapDrawable) d).getBitmap();
            File f = file(c);
            try (FileOutputStream out = new FileOutputStream(f)) {
                bm.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            Uri uri = Uri.parse("content://" + c.getPackageName() + ".pouaccess/" + FILE + "?t=" + System.currentTimeMillis());
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_TEXT, T.tr("Please read me the letters in this picture."));
            send.setClipData(ClipData.newRawUri("CAPTCHA", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, T.tr("Have the CAPTCHA read by"));
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(chooser);
        } catch (Throwable e) {
            Log.w(Init.TAG, "sharing the captcha", e);
            Toast.makeText(c, T.tr("Couldn't share the picture: " + e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    static File file(Context c) {
        File dir = new File(c.getCacheDir(), "pouaccess");
        dir.mkdirs();
        return new File(dir, FILE);
    }
}

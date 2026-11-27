package com.babayaga.scrapetest;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;

/**
 * BABAYAGA: the selection page. It only lets you choose where the data comes from.
 *
 *   Flashscore  opens FlashscoreActivity (the v3.1 Flashscore walker, unchanged)
 *   Statarea    opens StatareaActivity   (the Statarea walker)
 *
 * After the choice each one runs its own code exactly as before. The back key on the first page of
 * either one returns to this page; the back key here leaves the app.
 *
 * Files: MainActivity.java (this one), FlashscoreActivity.java, StatareaActivity.java, Core.java
 * (Flashscore uses it), and in app/src/main/assets: babayaga_wordmark.png and babayaga_bg.gif
 * (the app also runs without them).
 *
 * AndroidManifest.xml: MainActivity stays the launcher (and keeps the share intent-filter, if there
 * is one); the other two are added inside <application>:
 *   <activity android:name=".FlashscoreActivity" android:exported="false" />
 *   <activity android:name=".StatareaActivity" android:exported="false" />
 */
public class MainActivity extends Activity {

  private static final int BLACK = 0xFF000000;
  private static final int GREEN = 0xFF39FF6B;
  private static final int GREEN_HINT = 0x9939FF6B;

  private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

  private ImageView bgView;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);

    // A link shared from another app goes straight to the walker it belongs to.
    Intent in = getIntent();
    if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
      String shared = in.getStringExtra(Intent.EXTRA_TEXT);
      if (shared != null) {
        Intent fwd = new Intent(in);
        fwd.setClass(this, shared.contains("statarea.com")
            ? StatareaActivity.class : FlashscoreActivity.class);
        startActivity(fwd);
        finish();
        return;
      }
    }

    if (getActionBar() != null) getActionBar().hide();
    if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(BLACK);
    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

    FrameLayout shell = new FrameLayout(this);
    shell.setBackgroundColor(BLACK);

    bgView = new ImageView(this);
    bgView.setScaleType(ImageView.ScaleType.FIT_CENTER);   // the whole ball, centred, black around it
    shell.addView(bgView, new FrameLayout.LayoutParams(MATCH, MATCH));
    loadBackground();
    View dim = new View(this);
    dim.setBackgroundColor(0x8C000000);
    shell.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);

    // the wordmark, top centre
    FrameLayout head = new FrameLayout(this);
    head.setPadding(dp(16), dp(10), dp(16), dp(4));
    Bitmap wm = loadAssetBitmap("babayaga_wordmark.png", 1100);
    if (wm != null) {
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(wm);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
      head.addView(iv, new FrameLayout.LayoutParams(MATCH, dp(60), Gravity.CENTER));
    } else {
      TextView t = new TextView(this);
      t.setText("BABAYAGA");
      t.setTextColor(GREEN);
      t.setTextSize(30f);
      t.setGravity(Gravity.CENTER);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      head.addView(t, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
    }
    col.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

    // the choice, in the middle of the screen
    LinearLayout mid = new LinearLayout(this);
    mid.setOrientation(LinearLayout.VERTICAL);
    mid.setGravity(Gravity.CENTER);
    mid.setPadding(dp(24), dp(8), dp(24), dp(48));

    TextView cap = new TextView(this);
    cap.setText("Choose the data source");
    cap.setTextColor(GREEN);
    cap.setTextSize(22f);
    cap.setTypeface(Typeface.DEFAULT_BOLD);
    cap.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
    clp.bottomMargin = dp(24);
    mid.addView(cap, clp);

    mid.addView(makePill("Flashscore", v -> startActivity(new Intent(this, FlashscoreActivity.class))), pillParams(dp(14)));
    mid.addView(makePill("Statarea", v -> startActivity(new Intent(this, StatareaActivity.class))), pillParams(0));

    col.addView(mid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
    shell.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));
    setContentView(shell);
  }

  // ---------------------------------------------------------------- look

  private LinearLayout.LayoutParams pillParams(int bottomMargin) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
    lp.bottomMargin = bottomMargin;
    return lp;
  }

  /** A green-outline pill with green text and no fill (the same look as the other pages). */
  private Button makePill(String label, View.OnClickListener l) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextColor(GREEN);
    b.setTextSize(20f);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(0x00000000);
    g.setCornerRadius(dp(28));
    g.setStroke(dp(2), GREEN);
    b.setBackground(g);
    b.setMinHeight(dp(64));
    b.setOnClickListener(l);
    return b;
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  /** The flaming football (assets/babayaga_bg.gif), tinted neon green. No file: plain black. */
  private void loadBackground() {
    try {
      if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.Source src = ImageDecoder.createSource(getAssets(), "babayaga_bg.gif");
        Drawable d = ImageDecoder.decodeDrawable(src);
        d.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
        bgView.setImageDrawable(d);
        if (d instanceof AnimatedImageDrawable) {
          AnimatedImageDrawable ad = (AnimatedImageDrawable) d;
          ad.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
          ad.start();
        }
      } else {
        Bitmap b = loadAssetBitmap("babayaga_bg.gif", 1000);
        if (b != null) {
          bgView.setImageBitmap(b);
          bgView.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
        }
      }
    } catch (Throwable t) {
      // no background picture: plain black
    }
  }

  private Bitmap loadAssetBitmap(String name, int maxWidth) {
    try {
      BitmapFactory.Options o = new BitmapFactory.Options();
      o.inJustDecodeBounds = true;
      InputStream in = getAssets().open(name);
      BitmapFactory.decodeStream(in, null, o);
      in.close();
      int sample = 1;
      while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2;
      BitmapFactory.Options o2 = new BitmapFactory.Options();
      o2.inSampleSize = sample;
      InputStream in2 = getAssets().open(name);
      Bitmap b = BitmapFactory.decodeStream(in2, null, o2);
      in2.close();
      return b;
    } catch (Throwable t) {
      return null;
    }
  }
}
// END OF FILE MainActivity.java (selection page)

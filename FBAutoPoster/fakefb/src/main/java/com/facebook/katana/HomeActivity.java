package com.facebook.katana;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Fake home feed: a "What's on your mind?" box at the top, like Facebook. */
public class HomeActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = FakeFb.column(this);
        col.addView(FakeFb.label(this, "facebook", 26));
        TextView box = FakeFb.label(this, "What's on your mind?", 18);
        box.setClickable(true);
        box.setOnClickListener(v -> startActivity(new Intent(this, ComposerActivity.class)));
        col.addView(box);
        col.addView(FakeFb.label(this, "Someone shared a photo", 14));
        setContentView(col);
    }
}

package com.facebook.katana;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Opens facebook.com links: a group page, or the professional dashboard with earnings. */
public class LinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uri uri = getIntent().getData();
        String path = uri == null || uri.getPath() == null ? "" : uri.getPath();
        LinearLayout col = FakeFb.column(this);

        if (path.startsWith("/groups/")) {
            String group = path.substring("/groups/".length()).replaceAll("/+$", "");
            col.addView(FakeFb.label(this, "Group " + group, 22));
            TextView write = FakeFb.label(this, "Write something...", 18);
            write.setClickable(true);
            write.setOnClickListener(v -> startActivity(
                    new Intent(this, ComposerActivity.class).putExtra("group", group)));
            col.addView(write);
        } else if (path.startsWith("/professional_dashboard")) {
            col.addView(FakeFb.label(this, "Professional dashboard", 22));
            TextView mon = FakeFb.label(this, "Monetization", 16);
            mon.setClickable(true);
            col.addView(mon);
            col.addView(FakeFb.label(this, "Approximate earnings", 16));
            col.addView(FakeFb.label(this, "Last 28 days", 13));
            col.addView(FakeFb.label(this, "$12.34", 30));
        } else {
            col.addView(FakeFb.label(this, "Page not found", 18));
        }
        setContentView(col);
    }
}

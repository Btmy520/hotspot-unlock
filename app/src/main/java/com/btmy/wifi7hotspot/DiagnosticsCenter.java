package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;

/** Presentation-only grouping; expansion never issues commands or discards running work. */
public final class DiagnosticsCenter {
    private final View content;
    private final Button toggle;
    private boolean expanded;
    public DiagnosticsCenter(Activity activity, Bundle saved) {
        content = activity.findViewById(R.id.diagnostics_content);
        toggle = activity.findViewById(R.id.btn_diagnostics_toggle);
        expanded = saved != null && saved.getBoolean("diagnostics_expanded", false);
        toggle.setOnClickListener(view -> { expanded = !expanded; render(); });
        render();
    }
    public void save(Bundle out) { out.putBoolean("diagnostics_expanded", expanded); }
    private void render() {
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        toggle.setText(expanded ? R.string.diagnostics_collapse : R.string.diagnostics_expand);
    }
}

package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;

/**
 * Presentation-only diagnostics grouping; expansion never issues commands or discards running work.
 * 中文：纯界面展示用的诊断中心折叠容器；展开或收起绝不触发命令，也不会丢弃进行中的任务。
 */
public final class DiagnosticsCenter {
    private final View content;
    private final Button toggle;
    private boolean expanded;
    /**
     * Binds the diagnostics toggle views and restores expansion state from {@code saved}.
     * 中文：绑定诊断中心展开/收起控件，并从 {@code saved} 状态中恢复展开状态。
     */
    public DiagnosticsCenter(Activity activity, Bundle saved) {
        content = activity.findViewById(R.id.diagnostics_content);
        toggle = activity.findViewById(R.id.btn_diagnostics_toggle);
        expanded = saved != null && saved.getBoolean("diagnostics_expanded", false);
        toggle.setOnClickListener(view -> { expanded = !expanded; render(); });
        render();
    }
    /**
     * Persists the current expansion state into the Activity instance-state bundle.
     * 中文：将当前诊断中心的展开状态保存到 Activity 实例状态包中。
     */
    public void save(Bundle out) { out.putBoolean("diagnostics_expanded", expanded); }
    private void render() {
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        toggle.setText(expanded ? R.string.diagnostics_collapse : R.string.diagnostics_expand);
    }
}

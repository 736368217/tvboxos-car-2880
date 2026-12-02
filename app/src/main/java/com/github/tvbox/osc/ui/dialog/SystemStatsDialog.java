package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import java.util.List;

/** 播放页性能信息面板；只显示 TV 版实际能取得的数据。 */
public class SystemStatsDialog extends SettingSheetDialog {
    public interface Provider { List<String[]> snapshot(); }
    private final Provider provider;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 1000L); }
    };

    public SystemStatsDialog(@NonNull Context context, Provider provider) {
        super(context, "运行状态");
        this.provider = provider;
        refresh();
        handler.post(tick);
    }

    @Override public void dismiss() {
        handler.removeCallbacks(tick);
        super.dismiss();
    }

    private void refresh() {
        if (provider == null) return;
        clearRows();
        List<String[]> data = provider.snapshot();
        if (data == null) return;
        for (String[] row : data) {
            if (row != null && row.length >= 2) addRow(row[0], row[1], null);
        }
    }
}

package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import com.github.tvbox.osc.ui.adapter.SelectDialogAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.enhance.TvEnhance;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.VideoEnhanceHelper;
import com.orhanobut.hawk.Hawk;

/**
 * TV 版高级设置：把播放增强与播放器相关的开关放进一个遥控器可操作的设置面板。
 * 车机专属返回组件、车载 DRC 和系统音量入口不放进 TV，避免出现点了无效按钮。
 */
public class AdvancedSettingsDialog extends SettingSheetDialog {
    private final Runnable onChanged;

    public AdvancedSettingsDialog(@NonNull Context context, Runnable onChanged) {
        super(context, "高级设置");
        this.onChanged = onChanged;
        render();
    }

    private void render() {
        clearRows();

        addRow("播放增强", "滤镜、超分、补帧、音效统一设置", TvEnhance.summary(), v -> {
            VideoEnhanceDialog dialog = new VideoEnhanceDialog(getContext());
            dialog.setOnDismissListener(d -> {
                notifyChanged();
                render();
            });
            dialog.show();
        });

        addRow("音效", "均衡器、低音、环绕和响度", TvEnhance.audioName(), v -> {
            final int count = Math.max(1, TvEnhance.audioModeCount());
            final java.util.ArrayList<Integer> modes = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++) modes.add(i);
            SelectDialog<Integer> dialog = new SelectDialog<>(getContext());
            dialog.setTip("请选择音效");
            dialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<Integer>() {
                @Override
                public void click(Integer value, int pos) {
                    TvEnhance.setAudioMode(value);
                    TvEnhance.setAudioEnhancementEnabled(true);
                    notifyChanged();
                    render();
                    dialog.dismiss();
                }

                @Override
                public String getDisplay(Integer val) {
                    return TvEnhance.audioNameOf(val);
                }
            }, new androidx.recyclerview.widget.DiffUtil.ItemCallback<Integer>() {
                @Override public boolean areItemsTheSame(@NonNull Integer a, @NonNull Integer b) { return a.equals(b); }
                @Override public boolean areContentsTheSame(@NonNull Integer a, @NonNull Integer b) { return a.equals(b); }
            }, modes, TvEnhance.audioMode());
            dialog.show();
        });

        addRow("音效对比", "切换原始声音与增强音效", TvEnhance.audioCompareLabel(), v -> {
            TvEnhance.toggleAudioEnhancement();
            notifyChanged();
            render();
        });

        addRow("默认播放器", "当前 TV 版默认使用 ExoPlayer", "EXO播放器", null);

        addRow("解析 WebView", "控制网页解析使用的 WebView", 
                Hawk.get(HawkConfig.PARSE_WEBVIEW, true) ? "系统自带" : "XWalkView", v -> {
                    boolean next = !Hawk.get(HawkConfig.PARSE_WEBVIEW, true);
                    Hawk.put(HawkConfig.PARSE_WEBVIEW, next);
                    notifyChanged();
                    render();
                });

        addRow("窗口预览", "首页详情页小窗播放", 
                Hawk.get(HawkConfig.SHOW_PREVIEW, true) ? "开启" : "关闭", v -> {
                    boolean next = !Hawk.get(HawkConfig.SHOW_PREVIEW, true);
                    Hawk.put(HawkConfig.SHOW_PREVIEW, next);
                    notifyChanged();
                    render();
                });

        addRow("订阅缓存", "当前订阅下次启动优先使用缓存", "已启用", null);
        addRow("更新渠道", "R2 主通道，GitHub Release 兜底", "R2", null);
    }

    private void notifyChanged() {
        if (onChanged != null) onChanged.run();
    }
}

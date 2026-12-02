package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.player.controller.VodController;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放页菜单：把遥控器 MENU 从“只能选集”变成完整播放设置入口。
 * 每行确认都回调到 VodController 的公开动作，弹窗自己接管 DPAD/BACK。
 */
public class PlaybackMenuDialog extends BaseDialog {
    public interface Action {
        void run();
    }

    private final List<Action> actions = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private int selected;
    private android.widget.TextView title;
    private android.widget.LinearLayout list;

    public PlaybackMenuDialog(@NonNull Context context) {
        super(context);
        setContentView(R.layout.dialog_playback_menu);
    }

    public PlaybackMenuDialog add(String label, Action action) {
        labels.add(label);
        actions.add(action);
        return this;
    }

    @Override
    protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        title = findViewById(R.id.playbackMenuTitle);
        list = findViewById(R.id.playbackMenuList);
        render();
    }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            android.widget.TextView row = new android.widget.TextView(getContext());
            row.setText(labels.get(i));
            row.setTextSize(24);
            row.setTextColor(0xffffffff);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(30, 18, 30, 18);
            row.setMinHeight(64);
            row.setFocusable(true);
            row.setBackgroundResource(i == selected ? R.drawable.button_danmu_setting : R.drawable.shape_setting_model_focus);
            row.setOnClickListener(v -> invoke(index));
            list.addView(row);
        }
        if (selected < list.getChildCount()) list.getChildAt(selected).requestFocus();
    }

    private void invoke(int index) {
        if (index < 0 || index >= actions.size()) return;
        Action action = actions.get(index);
        if (action != null) action.run();
        dismiss();
    }

    @Override
    public boolean onKeyDown(int keyCode, @NonNull KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            selected = (selected + labels.size() - 1) % Math.max(1, labels.size());
            render();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            selected = (selected + 1) % Math.max(1, labels.size());
            render();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            invoke(selected);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            dismiss();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}

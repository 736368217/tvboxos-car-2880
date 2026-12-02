package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;

/** TV 遥控器可操作的设置面板底板：统一行样式、返回关闭和点击防抖。 */
class SettingSheetDialog extends BaseDialog {
    private final TextView title;
    private final TextView close;
    protected final LinearLayout rows;
    private long lastClickMs;
    private long shownAtMs;
    private static java.lang.ref.WeakReference<SettingSheetDialog> current;

    SettingSheetDialog(@NonNull Context context, String titleText) {
        super(context);
        setContentView(R.layout.dialog_setting_sheet);
        setCanceledOnTouchOutside(true);
        title = findViewById(R.id.title);
        title.setText(titleText);
        rows = findViewById(R.id.rows);
        close = findViewById(R.id.close);
        close.setOnClickListener(v -> {
            if (acceptClick()) dismiss();
        });
    }

    protected void clearRows() {
        if (rows != null) rows.removeAllViews();
    }

    protected TextView addRow(String name, String value, View.OnClickListener click) {
        LinearLayout row = (LinearLayout) LayoutInflater.from(getContext())
                .inflate(R.layout.item_dialog_setting_row, rows, false);
        ((TextView) row.findViewById(R.id.name)).setText(name);
        TextView valueView = row.findViewById(R.id.value);
        valueView.setText(value);
        if (click != null) {
            row.setOnClickListener(v -> {
                if (acceptClick()) click.onClick(v);
            });
        } else {
            row.setFocusable(false);
            row.setClickable(false);
        }
        rows.addView(row);
        return valueView;
    }

    protected TextView addRow(String name, String description, String value, View.OnClickListener click) {
        return addRow(name, value, click);
    }

    protected android.app.Activity ownerActivity() {
        Context context = getContext();
        while (context instanceof android.content.ContextWrapper) {
            if (context instanceof android.app.Activity) return (android.app.Activity) context;
            context = ((android.content.ContextWrapper) context).getBaseContext();
        }
        return context instanceof android.app.Activity ? (android.app.Activity) context : null;
    }

    protected void setCloseText(String text) {
        close.setText(text);
    }

    @Override
    public void show() {
        SettingSheetDialog previous = current == null ? null : current.get();
        if (previous != null && previous != this && previous.getClass() == getClass() && previous.isShowing()) {
            previous.dismiss();
        }
        super.show();
        shownAtMs = SystemClock.uptimeMillis();
        current = new java.lang.ref.WeakReference<>(this);
    }

    private boolean acceptClick() {
        long now = SystemClock.uptimeMillis();
        if (now - shownAtMs < 120L || now - lastClickMs < 400L) return false;
        lastClickMs = now;
        return true;
    }
}

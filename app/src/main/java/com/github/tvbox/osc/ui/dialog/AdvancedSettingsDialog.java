package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import android.Manifest;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.car.CarEnhance;
import com.github.tvbox.osc.car.InAppBackButton;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.ui.activity.AudioDiagnosticActivity;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import org.greenrobot.eventbus.EventBus;

import xyz.doikki.videoplayer.exo.CarAudioDynamicsEngine.Mode;
import xyz.doikki.videoplayer.render.VideoEnhanceTiers;

/** Advanced settings using the same sheet and option rows as the original app dialogs. */
public class AdvancedSettingsDialog extends SettingSheetDialog {
    private final Runnable onChanged;

    public AdvancedSettingsDialog(@NonNull Context context, Runnable onChanged) {
        super(context, "高级设置");
        this.onChanged = onChanged;
        render();
    }

    private void render() {
        clearRows();
        final Activity owner = ownerActivity();

        addRow("增强音量", "原始声音、车载均衡、高速压缩或智能人声(V8)", CarEnhance.audioProcessingMode().label, v ->
                new AudioModeDialog(getContext(), CarEnhance.audioProcessingMode(), mode -> {
                    CarEnhance.setAudioProcessingMode(mode);
                    notifyChanged();
                    render();
                }).show());

        addRow("应用内音量", "播放页左右区域上下滑动调整，不修改系统音量",
                Math.round(CarEnhance.appGain() * 100) + "%", null);

        addRow("音量测试片", "使用当前 EXO 音频处理档位播放内置诊断片", "播放", v -> {
            if (owner != null) owner.startActivity(new Intent(owner, AudioDiagnosticActivity.class));
        });

        int srPref = CarEnhance.preferredSrTier();
        addRow("超分档位", "播放页「超分补帧」开关开启时使用的超分档位（当前：" + (CarEnhance.videoSrEnabled() ? "已开启" : "已关闭") + "）",
                "Lv" + srPref + " " + VideoEnhanceTiers.srName(srPref), v -> showTierPicker(true));

        int memcPref = CarEnhance.preferredMemcTier();
        addRow("补帧档位", "播放页「超分补帧」开关开启时使用的补帧档位（当前：" + (CarEnhance.videoInterpEnabled() ? "已开启" : "已关闭") + "）",
                "Lv" + memcPref + " " + VideoEnhanceTiers.memcName(memcPref), v -> showTierPicker(false));

        String backState = InAppBackButton.isEnabled() ? "已开启" : "已关闭";
        addRow("本应用返回", "边缘手势返回组件", backState, v -> {
            InAppBackButton.setEnabled(owner, !InAppBackButton.isEnabled());
            notifyChanged();
            render();
        });

        addRow("carclash 返回状态", "只有 carclash 提供只读状态接口后才能精确判断",
                InAppBackButton.carClashBackSummary(getContext()), null);

        String side = InAppBackButton.getSide();
        addRow("触发位置", "从屏幕边缘向内滑动", HawkConfig.BACK_SIDE_RIGHT.equals(side) ? "右侧" : "左侧", v -> {
            InAppBackButton.setSide(owner, HawkConfig.BACK_SIDE_RIGHT.equals(side)
                    ? HawkConfig.BACK_SIDE_LEFT : HawkConfig.BACK_SIDE_RIGHT);
            notifyChanged();
            render();
        });

        int seconds = InAppBackButton.getHideSeconds();
        addRow("提示自动隐藏", "隐藏后仍可从边缘发起手势", seconds == 0 ? "常驻" : seconds + " 秒", v -> {
            InAppBackButton.setHideSeconds(owner, seconds == 4 ? 6 : seconds == 6 ? 8 : seconds == 8 ? 0 : 4);
            notifyChanged();
            render();
        });

        boolean brightness = Hawk.get(HawkConfig.BRIGHTNESS_GESTURE, false);
        addRow("亮度手势", "播放页左侧上下滑动调整窗口亮度", brightness ? "已开启" : "跟随系统", v -> {
            Hawk.put(HawkConfig.BRIGHTNESS_GESTURE, !brightness);
            notifyChanged();
            render();
        });

        addRow("订阅缓存", "首页优先使用缓存；这里立即拉取并刷新首页", "立即更新", v -> {
            if (owner == null) return;
            Toast.makeText(getContext(), "正在更新订阅…", Toast.LENGTH_SHORT).show();
            ApiConfig.get().loadConfig(false, new ApiConfig.LoadConfigCallback() {
                @Override public void notice(String msg) { }

                @Override public void success() {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_HOME_SOURCE_CHANGE, 0));
                    Toast.makeText(getContext(), "订阅已更新", Toast.LENGTH_SHORT).show();
                }

                @Override public void error(String msg) {
                    Toast.makeText(getContext(), "更新失败：" + msg, Toast.LENGTH_SHORT).show();
                }
            }, owner);
        });

        boolean cabinRec = com.github.tvbox.osc.diag.CabinAudioRecorder.isEnabled();
        addRow("行车诊断录音上云",
                "播放时自动录制 60s AAC 分片上云并观测车内底噪（AI/通话时自动让行，默认关）",
                com.github.tvbox.osc.diag.CabinAudioRecorder.get().statusSummary(), v -> {
            if (!cabinRec) {
                if (!com.github.tvbox.osc.diag.CabinAudioRecorder.hasRecordPermission(getContext())) {
                    if (owner != null) {
                        ActivityCompat.requestPermissions(owner, new String[]{Manifest.permission.RECORD_AUDIO}, 1041);
                        Toast.makeText(getContext(), "请授予麦克风权限后再次开启自动录音", Toast.LENGTH_LONG).show();
                    }
                } else if (com.github.tvbox.osc.diag.CabinAudioRecorder.setEnabled(getContext(), true)) {
                    Toast.makeText(getContext(), "已开启播放自动录音上云（退出播放即停）", Toast.LENGTH_SHORT).show();
                }
            } else {
                com.github.tvbox.osc.diag.CabinAudioRecorder.setEnabled(getContext(), false);
                Toast.makeText(getContext(), "已关闭播放诊断录音", Toast.LENGTH_SHORT).show();
            }
            notifyChanged();
            render();
        });

        com.github.tvbox.osc.diag.VehicleSpeedMonitor.get().ensureStarted(getContext());
        addRow("车速/车况检测",
                "只读接入 CarPropertyManager 车速属性（U1 实车验证）",
                com.github.tvbox.osc.diag.VehicleSpeedMonitor.get().statusSummary(), v -> {
            if (!com.github.tvbox.osc.diag.VehicleSpeedMonitor.hasPermission(
                    getContext(), com.github.tvbox.osc.diag.VehicleSpeedMonitor.PERM_CAR_SPEED) && owner != null) {
                ActivityCompat.requestPermissions(owner, new String[]{
                        com.github.tvbox.osc.diag.VehicleSpeedMonitor.PERM_CAR_SPEED,
                        com.github.tvbox.osc.diag.VehicleSpeedMonitor.PERM_CAR_POWERTRAIN
                }, 1042);
                Toast.makeText(getContext(), "已发起车速权限申请，授权后点此刷新", Toast.LENGTH_LONG).show();
            } else {
                com.github.tvbox.osc.diag.VehicleSpeedMonitor.get().reconnect(getContext());
                Toast.makeText(getContext(), com.github.tvbox.osc.diag.VehicleSpeedMonitor.get().statusSummary(), Toast.LENGTH_SHORT).show();
            }
            render();
        });

        addRow("录音自测 (5秒)", "独立验证开麦、底噪与 AAC 编码", "开始自测", v -> {
            Toast.makeText(getContext(), "正在自测录音 5 秒…", Toast.LENGTH_SHORT).show();
            com.github.tvbox.osc.diag.CabinAudioRecorder.get().runSelfTest(getContext(), msg -> {
                if (owner != null) {
                    owner.runOnUiThread(() -> {
                        Toast.makeText(getContext(), msg, Toast.LENGTH_LONG).show();
                        render();
                    });
                }
            });
        });

        addRow("导出诊断包", "打包全部本地日志与录音到下载目录/局域网", "导出 ZIP", v -> {
            final android.content.Context ctx = getContext();
            Toast.makeText(ctx, "正在打包诊断包…", Toast.LENGTH_SHORT).show();
            // 本地缓存最多 32 MB，压缩必须离开主线程，否则会 ANR。
            new Thread(() -> {
                final java.io.File zip = com.github.tvbox.osc.diag.DiagLog.exportDiagnosticZip(ctx);
                final String lan = com.github.tvbox.osc.server.ControlManager.get().getAddress(true);
                if (owner == null) return;
                owner.runOnUiThread(() -> {
                    if (zip != null && zip.isFile()) {
                        String hint = "已导出 " + (zip.length() / 1024) + "KB：" + zip.getName();
                        if (lan != null && !lan.isEmpty()) hint += "\n局域网下载：" + lan + "/diag.zip";
                        Toast.makeText(getContext(), hint, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(getContext(), "导出失败：暂无可用日志", Toast.LENGTH_SHORT).show();
                    }
                });
            }, "diag-zip-export").start();
        });

        addRow("诊断日志上传", "上传当前诊断批次到发布通道", "立即上传", v -> {
            com.github.tvbox.osc.diag.DiagLog.event("diag_upload_manual");
            com.github.tvbox.osc.diag.DiagLog.uploadNow();
            Toast.makeText(getContext(), com.github.tvbox.osc.diag.DiagLog.status(), Toast.LENGTH_LONG).show();
        });

        addRow("诊断信息", "复制版本与当前功能状态", "复制", v -> {
            ClipboardManager clipboard = (ClipboardManager) getContext()
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("TVBox 诊断",
                        "TVBox " + BuildConfig.VERSION_NAME
                                + "\nvolume=" + Math.round(CarEnhance.appGain() * 100) + "%"
                                + "\naudio=" + CarEnhance.audioProcessingMode().label
                                + "\nback=" + InAppBackButton.getMode()
                                + "\ncarclash=" + InAppBackButton.carClashBackSummary(getContext())
                                + "\nspeed=" + com.github.tvbox.osc.diag.VehicleSpeedMonitor.get().statusSummary()
                                + "\ncabinRec=" + com.github.tvbox.osc.diag.CabinAudioRecorder.get().statusSummary()));
            }
            Toast.makeText(getContext(), "诊断信息已复制", Toast.LENGTH_SHORT).show();
        });
    }

    private void showTierPicker(final boolean superResolution) {
        SettingSheetDialog picker = new SettingSheetDialog(getContext(), superResolution ? "超分档位" : "补帧档位");
        int current = superResolution ? CarEnhance.preferredSrTier() : CarEnhance.preferredMemcTier();
        int maxTier = superResolution ? VideoEnhanceTiers.SR_ANIME : VideoEnhanceTiers.MEMC_SAFE_FLOW;
        for (int tier = 1; tier <= maxTier; tier++) {
            final int selected = tier;
            String label = "Lv" + tier + " " + (superResolution
                    ? VideoEnhanceTiers.srName(tier) : VideoEnhanceTiers.memcName(tier));
            picker.addOption(label, tier == current, v -> {
                if (superResolution) {
                    CarEnhance.setPreferredSrTier(selected);
                } else {
                    CarEnhance.setPreferredMemcTier(selected);
                }
                notifyChanged();
                render();
                picker.dismiss();
            });
        }
        picker.setCloseText("关闭");
        picker.show();
    }

    private void notifyChanged() {
        if (onChanged != null) onChanged.run();
    }
}

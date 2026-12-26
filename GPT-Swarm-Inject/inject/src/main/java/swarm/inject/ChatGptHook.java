package swarm.inject;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class ChatGptHook implements IXposedHookLoadPackage {
    private static final String CHATGPT = "com.openai.chatgpt";
    private static final String SWARM = "swarm.inject.edition";
    private static final WeakHashMap<Activity, WeakReference<View>> BUTTONS = new WeakHashMap<>();

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!CHATGPT.equals(lp.packageName)) return;
        XposedBridge.log("GPTSwarmInject: loaded in ChatGPT process");
        try {
            XposedBridge.hookAllMethods(Activity.class, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof Activity)) return;
                    Activity activity = (Activity) param.thisObject;
                    if (!CHATGPT.equals(activity.getPackageName()) || activity.isFinishing()) return;
                    activity.getWindow().getDecorView().post(() -> attach(activity));
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("GPTSwarmInject: hook failed: " + t);
        }
    }

    private static void attach(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup)) return;
            WeakReference<View> ref = BUTTONS.get(activity);
            View old = ref == null ? null : ref.get();
            if (old != null && old.getParent() == decor) return;

            TextView button = new TextView(activity);
            button.setText("SWARM");
            button.setTextColor(Color.WHITE);
            button.setTextSize(12);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            button.setGravity(Gravity.CENTER);
            int h = dp(activity, 40);
            button.setPadding(dp(activity, 13), 0, dp(activity, 13), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.rgb(25, 32, 46));
            bg.setCornerRadius(dp(activity, 22));
            bg.setStroke(dp(activity, 1), Color.rgb(93, 177, 255));
            button.setBackground(bg);
            button.setElevation(dp(activity, 8));
            button.setOnClickListener(v -> showPanel(activity));

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, h, Gravity.TOP | Gravity.END);
            params.topMargin = dp(activity, 150);
            params.rightMargin = dp(activity, 8);
            ((ViewGroup) decor).addView(button, params);
            BUTTONS.put(activity, new WeakReference<>(button));
        } catch (Throwable t) {
            XposedBridge.log("GPTSwarmInject: overlay attach failed: " + t);
        }
    }

    private static void showPanel(Activity activity) {
        if (activity.isFinishing()) return;
        new AlertDialog.Builder(activity)
            .setTitle("GPT Swarm")
            .setItems(new String[]{"Отправить скопированный текст как новую задачу", "Открыть GPT Swarm"}, (dialog, which) -> {
                if (which == 0) sendClipboard(activity);
                else openSwarm(activity, null);
            })
            .setNegativeButton("Закрыть", null)
            .show();
    }

    private static void sendClipboard(Activity activity) {
        try {
            ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
            ClipData clip = cm == null ? null : cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                Toast.makeText(activity, "Сначала скопируйте нужный текст в ChatGPT", Toast.LENGTH_LONG).show();
                return;
            }
            CharSequence value = clip.getItemAt(0).coerceToText(activity);
            String text = value == null ? "" : value.toString();
            if (text.trim().isEmpty()) {
                Toast.makeText(activity, "Буфер обмена пуст", Toast.LENGTH_SHORT).show();
                return;
            }
            if (text.length() > 50000) text = text.substring(0, 50000);
            openSwarm(activity, text);
        } catch (Throwable t) {
            Toast.makeText(activity, "Не удалось прочитать буфер обмена", Toast.LENGTH_LONG).show();
            XposedBridge.log("GPTSwarmInject: clipboard error: " + t);
        }
    }

    private static void openSwarm(Activity activity, String prompt) {
        try {
            Intent intent;
            if (prompt != null) {
                intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.setPackage(SWARM);
                intent.putExtra(Intent.EXTRA_TEXT, prompt);
                intent.putExtra("swarm_new_task", true);
            } else {
                intent = activity.getPackageManager().getLaunchIntentForPackage(SWARM);
                if (intent == null) {
                    Toast.makeText(activity, "Сначала установите GPT Swarm Inject Edition", Toast.LENGTH_LONG).show();
                    return;
                }
            }
            activity.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(activity, "Не удалось открыть GPT Swarm", Toast.LENGTH_LONG).show();
            XposedBridge.log("GPTSwarmInject: launch error: " + t);
        }
    }

    private static int dp(Activity a, float value) {
        return (int) (value * a.getResources().getDisplayMetrics().density + 0.5f);
    }
}
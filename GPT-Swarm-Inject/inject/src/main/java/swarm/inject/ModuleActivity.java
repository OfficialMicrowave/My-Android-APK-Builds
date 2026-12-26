package swarm.inject;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class ModuleActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = dp(22);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(17, 20, 27));
        TextView title = text("GPT Swarm Inject 0.1.0", 24, true);
        title.setTextColor(Color.WHITE);
        root.addView(title);
        TextView body = text("Модуль добавляет кнопку SWARM в ChatGPT.\n\n1. Установите этот APK.\n2. Откройте Vector Manager → Modules.\n3. Включите GPT Swarm Inject.\n4. В Scope отметьте только ChatGPT (com.openai.chatgpt).\n5. Перезапустите ChatGPT.\n\nКнопка SWARM откроет панель. Передача текста происходит только после вашего нажатия и использует системный буфер обмена. Модуль не читает переписки, пароли или токены автоматически.\n\nУстановите GPT Swarm Inject Edition отдельно от обычного GPT Swarm.", 16, false);
        body.setTextColor(Color.rgb(210, 216, 228));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(18);
        root.addView(body, lp);
        TextView status = text("Пакет ChatGPT: com.openai.chatgpt\nПакет GPT Swarm Inject Edition: swarm.inject.edition", 13, false);
        status.setTextColor(Color.rgb(145, 157, 177));
        lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(24);
        root.addView(status, lp);
        setContentView(root);
    }
    private TextView text(String value, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        if (bold) v.setTypeface(null, 1);
        return v;
    }
    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
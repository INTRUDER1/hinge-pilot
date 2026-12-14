package com.example.hingepilot;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Settings: API keys and models. Keys are stored only on this phone. */
public class MainActivity extends Activity {

    private SharedPreferences p;
    private LinearLayout box;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences(AiClient.PREFS, MODE_PRIVATE);
        String imported = importEnv();
        ScrollView sv = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad * 2, pad, pad);
        sv.addView(box);
        setContentView(sv);

        title("Hinge Pilot");
        note("1. Add at least one key below and Save.\n2. Turn on Hinge Pilot in Accessibility.\n3. Open Hinge on a profile and tap the ✨ bubble.\n\n"
            + "Auto uses Groq (free). Pick Claude or Gemini on the chips in the ✨ panel when you want them. "
            + "If Groq fails, Auto falls back to Gemini → Claude (within your budget) → ChatGPT. "
            + "It only likes + types after you tap \"Like + type\", and never presses Send.");

        EditText claude = field("Claude API key (sk-ant-...)", "claude_key", true);
        EditText claudeModel = field("Claude model", "claude_model", false);
        if (claudeModel.getText().length() == 0) claudeModel.setText(AiClient.DEFAULT_CLAUDE_MODEL);
        note("claude-opus-5-5 = best openers. claude-haiku-5-5 = much cheaper, a bit weaker.");
        EditText budget = field("Claude budget in USD (stops using Claude after this)", "claude_budget_usd_txt", false);
        if (budget.getText().length() == 0) budget.setText(String.valueOf(AiClient.budget(p)));
        budget.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        TextView spent = new TextView(this);
        Runnable showSpent = () -> spent.setText(String.format("Claude spent by this app: $%.3f of $%.2f", AiClient.spent(p), AiClient.budget(p)));
        showSpent.run();
        box.addView(spent);
        Button reset = new Button(this);
        reset.setText("Reset spend counter (after you top up)");
        reset.setOnClickListener(v -> { p.edit().putFloat("claude_spent_usd", 0f).apply(); showSpent.run(); });
        box.addView(reset);
        EditText gemini = field("Gemini API key (free tier, fallback)", "gemini_key", true);
        EditText geminiModel = field("Gemini model", "gemini_model", false);
        if (geminiModel.getText().length() == 0) geminiModel.setText(AiClient.DEFAULT_GEMINI_MODEL);
        EditText groq = field("Groq API key (free, 2nd fallback)", "groq_key", true);
        EditText groqModel = field("Groq model", "groq_model", false);
        if (groqModel.getText().length() == 0) groqModel.setText(AiClient.DEFAULT_GROQ_MODEL);
        EditText openai = field("OpenAI API key (optional, last fallback)", "openai_key", true);
        EditText openaiModel = field("OpenAI model", "openai_model", false);
        if (openaiModel.getText().length() == 0) openaiModel.setText(AiClient.DEFAULT_OPENAI_MODEL);

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(v -> {
            p.edit()
                .putString("claude_key", claude.getText().toString().trim())
                .putString("claude_model", claudeModel.getText().toString().trim())
                .putString("gemini_key", gemini.getText().toString().trim())
                .putString("gemini_model", geminiModel.getText().toString().trim())
                .putString("groq_key", groq.getText().toString().trim())
                .putString("groq_model", groqModel.getText().toString().trim())
                .putString("openai_key", openai.getText().toString().trim())
                .putString("openai_model", openaiModel.getText().toString().trim())
                .apply();
            try {
                float bud = Float.parseFloat(budget.getText().toString().trim());
                p.edit().putFloat("claude_budget_usd", bud).putString("claude_budget_usd_txt", String.valueOf(bud)).apply();
            } catch (NumberFormatException ignored) { }
            showSpent.run();
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        });
        box.addView(save);

        Button acc = new Button(this);
        acc.setText("Open Accessibility settings");
        acc.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        box.addView(acc);
        if (imported != null) Toast.makeText(this, imported, Toast.LENGTH_LONG).show();
    }

    /** One-time import of keys from files/import.env (pushed from the laptop), then the file is deleted. */
    private String importEnv() {
        java.io.File f = new java.io.File(getFilesDir(), "import.env");
        if (!f.exists()) return null;
        java.util.List<String> got = new java.util.ArrayList<>();
        SharedPreferences.Editor ed = p.edit();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\s*(?:export\\s+)?([A-Za-z_][A-Za-z0-9_]*)\\s*[:=]\\s*[\"']?([^\"'\\s]+)[\"']?\\s*$").matcher(line);
                if (!m.find()) continue;
                String name = m.group(1).toUpperCase(), val = m.group(2);
                String pref = name.contains("CLAUDE") || name.contains("ANTHROPIC") ? "claude_key"
                    : name.contains("GEMINI") || name.contains("GOOGLE") ? "gemini_key"
                    : name.contains("GROQ") ? "groq_key"
                    : name.contains("OPENAI") || name.contains("CHATGPT") || name.contains("GPT") ? "openai_key" : null;
                if (pref != null) { ed.putString(pref, val); got.add(pref.replace("_key", "")); }
            }
        } catch (java.io.IOException e) {
            return "Key import failed: " + e.getMessage();
        } finally {
            f.delete();
        }
        ed.apply();
        return got.isEmpty() ? "No keys found in import file" : "Imported keys: " + String.join(", ", got);
    }

    private void title(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(26); box.addView(t); }
    private void note(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(13); t.setPadding(0, 10, 0, 16); box.addView(t); }

    private EditText field(String hint, String key, boolean secret) {
        TextView l = new TextView(this); l.setText(hint); l.setPadding(0, 18, 0, 0); box.addView(l);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(p.getString(key, ""));
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(e);
        return e;
    }
}

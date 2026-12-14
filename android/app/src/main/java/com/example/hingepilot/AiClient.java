package com.example.hingepilot;

import android.content.Context;
import android.content.SharedPreferences;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Writes openers. Tries Claude first; if that fails (credit used up, bad key, outage) falls back to Gemini, then ChatGPT. */
public class AiClient {

    public static final String PREFS = "pilot";
    public static final String DEFAULT_CLAUDE_MODEL = "claude-opus-5-5";
    public static final String DEFAULT_GEMINI_MODEL = "gemini-2.5-flash";
    public static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    public static final String DEFAULT_GROQ_MODEL = "openai/gpt-oss-120b";
    public static final float DEFAULT_CLAUDE_BUDGET_USD = 5f;

    /** $ per million tokens {input, output}. Output includes thinking tokens, which are billed. */
    static double[] price(String model) {
        if (model.startsWith("claude-haiku-5-5")) return new double[]{0.10, 0.50};
        if (model.startsWith("claude-sonnet-5")) return new double[]{2, 10};
        if (model.startsWith("claude-opus-5-5")) return new double[]{4, 20};
        if (model.startsWith("claude-fable-5-2")) return new double[]{8, 40};
        if (model.startsWith("claude-fable")) return new double[]{10, 50};
        return new double[]{5, 25};   // unknown: assume Opus-class so the budget errs on the safe side
    }

    public static float spent(SharedPreferences p) { return p.getFloat("claude_spent_usd", 0f); }
    public static float budget(SharedPreferences p) { return p.getFloat("claude_budget_usd", DEFAULT_CLAUDE_BUDGET_USD); }

    static final String SYSTEM = Prompts.SYSTEM;

    public static class Opener { public String target, text, why, style = "", provider = ""; }

    public static class Result {
        public String vibe = "", tip = "", provider, note = "";
        public int interest = -1, best;
        public List<Opener> openers = new ArrayList<>();
    }

    private final SharedPreferences p;
    private final java.io.File historyFile;
    public AiClient(Context ctx) {
        p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        java.io.File dir = ctx.getExternalFilesDir(null);
        historyFile = new java.io.File(dir != null ? dir : ctx.getFilesDir(), "history.jsonl");
    }

    /** One JSON line per event, kept on the phone so the style can be tuned from real data later.
     *  Pull it with: adb pull /sdcard/Android/data/com.example.hingepilot/files/history.jsonl */
    private void log(JSONObject o) {
        try {
            o.put("ts", System.currentTimeMillis());
            synchronized (AiClient.class) {
                try (java.io.FileWriter w = new java.io.FileWriter(historyFile, true)) { w.write(o.toString() + "\n"); }
            }
        } catch (Exception ignored) { }
    }

    private void logResult(String kind, String prompt, Result r, List<String> dropped) {
        try {
            JSONArray ops = new JSONArray();
            for (Opener o : r.openers)
                ops.put(new JSONObject().put("text", o.text).put("style", o.style).put("target", o.target).put("provider", o.provider));
            log(new JSONObject().put("kind", kind).put("provider", r.provider).put("vibe", r.vibe)
                .put("interest", r.interest).put("tip", r.tip).put("best", r.best).put("v", Prompts.VERSION).put("dropped", new JSONArray(dropped)).put("prompt", prompt).put("openers", ops));
        } catch (Exception ignored) { }
    }
    public boolean autoChat() { return p.getBoolean("auto_chat", true); }
    public void setAutoChat(boolean on) { p.edit().putBoolean("auto_chat", on).apply(); }

    // ---------- "training": lines the user actually picked become style examples ----------
    public void remember(String line) {
        try { log(new JSONObject().put("kind", "picked").put("text", line)); } catch (Exception ignored) { }
        try {
            JSONArray a = new JSONArray(p.getString("picked", "[]"));
            JSONArray out = new JSONArray().put(line);
            // 60, not 15: the whole list is also what new lines are checked against for repeats
            for (int i = 0; i < a.length() && out.length() < 60; i++) if (!a.getString(i).equals(line)) out.put(a.getString(i));
            p.edit().putString("picked", out.toString()).apply();
        } catch (Exception ignored) { }
    }

    public int rememberedCount() {
        try { return new JSONArray(p.getString("picked", "[]")).length(); } catch (Exception e) { return 0; }
    }

    private List<String> picked() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("picked", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }

    // ---------- engines the user can pick in the panel ----------
    public static class Engine {
        public final String id, label, keyPref;
        Engine(String id, String label, String keyPref) { this.id = id; this.label = label; this.keyPref = keyPref; }
    }
    public static final Engine[] ENGINES = {
        new Engine("auto", "Auto (Groq)", null),
        new Engine("all", "All 3 ✦", null),
        new Engine("claude:claude-opus-5-5", "Claude Opus", "claude_key"),
        new Engine("claude:claude-sonnet-5-5", "Claude Sonnet", "claude_key"),
        new Engine("claude:claude-haiku-5-5", "Claude Haiku", "claude_key"),
        new Engine("gemini", "Gemini", "gemini_key"),
        new Engine("groq", "Groq", "groq_key"),
        new Engine("openai", "ChatGPT", "openai_key"),
    };

    /** Engines that have a key saved (Auto always shown). */
    public List<Engine> available() {
        List<Engine> out = new ArrayList<>();
        for (Engine e : ENGINES) if (e.keyPref == null || !p.getString(e.keyPref, "").trim().isEmpty()) out.add(e);
        return out;
    }

    public String engine() { return p.getString("engine", "auto"); }
    public void setEngine(String id) { p.edit().putString("engine", id).apply(); }

    public Result generateOpeners(String name, List<String> lines, String photoNote, List<String> avoid) throws Exception {
        return checked("opener", lines, avoid, av -> Prompts.opener(name, lines, photoNote, picked(), av));
    }

    public Result generateReplies(String name, List<String> chat, List<String> profile, String note, List<String> avoid) throws Exception {
        String now = new java.text.SimpleDateFormat("EEE d MMM yyyy, h:mma", java.util.Locale.ENGLISH).format(new java.util.Date());
        return checked("reply", null, avoid, av -> Prompts.reply(name, chat, profile, note, picked(), av, now));
    }

    private interface PromptFor { String with(List<String> avoid); }

    /** Generates, then drops stock lines and near-copies of lines already sent. Asks once more if too few are left. */
    private Result checked(String kind, List<String> profile, List<String> avoid, PromptFor prompt) throws Exception {
        List<String> av = new ArrayList<>(avoid == null ? new ArrayList<>() : avoid);
        String pr = prompt.with(av);
        Result r = generate(pr);
        List<Opener> all = new ArrayList<>(r.openers);
        List<String> dropped = new ArrayList<>();
        keepGood(r, profile, av, dropped);
        if (r.openers.size() < 3) {
            for (Opener o : all) av.add(o.text);
            try {
                Result more = generate(prompt.with(av));
                all.addAll(more.openers);
                keepGood(more, profile, av, dropped);
                boolean none = r.openers.isEmpty();
                for (Opener o : more.openers) if (r.openers.size() < 4) r.openers.add(o);
                if (none) r.best = more.best;
            } catch (Exception ignored) { }   // keep whatever the first try gave
        }
        if (r.openers.isEmpty()) {            // better a weak line than an empty panel
            r.openers.addAll(all.subList(0, Math.min(4, all.size())));
            r.best = 0;
        }
        logResult(kind, pr, r, dropped);
        return r;
    }

    private void keepGood(Result r, List<String> profile, List<String> avoid, List<String> dropped) {
        List<String> sent = picked();
        Opener best = r.best >= 0 && r.best < r.openers.size() ? r.openers.get(r.best) : null;
        List<Opener> good = new ArrayList<>();
        for (Opener o : r.openers) {
            if (profile != null) o.target = Prompts.snapTarget(o.target, profile);
            if (Prompts.stock(o.text) || (profile != null && Prompts.forcedRide(o.text, profile)) || Prompts.similarToAny(o.text, sent) || Prompts.similarToAny(o.text, avoid)) dropped.add(o.text);
            else good.add(o);
        }
        r.openers = good;
        r.best = Math.max(0, good.indexOf(best));
    }

    /** "All 3": Claude, Gemini and Groq answer in parallel; the panel shows every idea, tagged by source. */
    private Result generateAll(String prompt) throws Exception {
        String claudeModel = p.getString("claude_model", DEFAULT_CLAUDE_MODEL).trim();
        List<String> ids = new ArrayList<>();
        if (!p.getString("claude_key", "").trim().isEmpty() && spent(p) < budget(p))
            ids.add("claude:" + (claudeModel.isEmpty() ? DEFAULT_CLAUDE_MODEL : claudeModel));
        if (!p.getString("gemini_key", "").trim().isEmpty()) ids.add("gemini");
        if (!p.getString("groq_key", "").trim().isEmpty()) ids.add("groq");
        if (!p.getString("openai_key", "").trim().isEmpty()) ids.add("openai");
        if (ids.isEmpty()) throw new Exception("No API key set (or Claude budget used up).");

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(ids.size());
        List<java.util.concurrent.Future<Result>> fs = new ArrayList<>();
        for (String id : ids) fs.add(pool.submit(() -> run(id, prompt)));
        Result merged = null;
        List<String> errors = new ArrayList<>(), ok = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            try {
                Result r = fs.get(i).get(120, TimeUnit.SECONDS);
                ok.add(r.provider);
                // best idea of each engine first, then the rest
                List<Opener> ordered = new ArrayList<>();
                if (r.best >= 0 && r.best < r.openers.size()) ordered.add(r.openers.get(r.best));
                for (int k = 0; k < r.openers.size(); k++) if (k != r.best) ordered.add(r.openers.get(k));
                if (merged == null) {   // Claude (first in list) sets the read; others add ideas
                    merged = new Result();
                    merged.vibe = r.vibe; merged.tip = r.tip; merged.interest = r.interest; merged.best = 0;
                }
                for (int k = 0; k < ordered.size() && k < 3; k++) merged.openers.add(ordered.get(k));
            } catch (Exception e) { errors.add(label(ids.get(i)) + ": " + shortMsg(e)); }
        }
        pool.shutdownNow();
        if (merged == null) throw new Exception(String.join("\n", errors));
        merged.provider = String.join(" + ", ok);
        merged.note = String.join("; ", errors);
        return merged;
    }

    private Result generate(String prompt) throws Exception {
        String eng = engine();
        if (eng.equals("all")) return generateAll(prompt);
        List<String> errors = new ArrayList<>();
        if (!eng.equals("auto")) {
            try { return run(eng, prompt); }
            catch (Exception e) { throw new Exception(label(eng) + ": " + shortMsg(e) + "\n\nPick another engine above, or Auto."); }
        }
        // Auto = Groq (free) first. Claude / Gemini run when picked on a chip; here they are only backups if Groq fails.
        String claudeModel = p.getString("claude_model", DEFAULT_CLAUDE_MODEL).trim();
        String[] chain = {"groq", "gemini", "claude:" + (claudeModel.isEmpty() ? DEFAULT_CLAUDE_MODEL : claudeModel), "openai"};
        for (String id : chain) {
            String keyPref = id.startsWith("claude") ? "claude_key" : id + "_key";
            if (p.getString(keyPref, "").trim().isEmpty()) continue;
            try { Result r = run(id, prompt); r.note = String.join("; ", errors); return r; }
            catch (Exception e) { errors.add(label(id) + ": " + shortMsg(e)); }
        }
        if (errors.isEmpty()) throw new Exception("No API key set. Open the Hinge Pilot app and add one.");
        throw new Exception(String.join("\n", errors));
    }

    static String label(String id) {
        for (Engine e : ENGINES) if (e.id.equals(id)) return e.label;
        return id.startsWith("claude:") ? "Claude (" + id.substring(7) + ")" : id;
    }

    /** Small models sometimes return broken JSON. That's worth one more try before showing an error. */
    private Result run(String id, String prompt) throws Exception {
        try { return runOnce(id, prompt); }
        catch (org.json.JSONException e) { return runOnce(id, prompt); }
    }

    private Result runOnce(String id, String prompt) throws Exception {
        if (id.startsWith("claude:")) {
            String key = p.getString("claude_key", "").trim();
            if (key.isEmpty()) throw new Exception("no Claude key");
            if (spent(p) >= budget(p)) throw new Exception(String.format("$%.2f budget used up (reset it in the app)", budget(p)));
            return parse(callClaude(key, id.substring(7), prompt), label(id));
        }
        switch (id) {
            case "gemini":
                return parse(callGemini(p.getString("gemini_key", "").trim(), prompt), "Gemini");
            case "groq": {
                String m = p.getString("groq_model", DEFAULT_GROQ_MODEL).trim();
                return parse(callChatCompletions("https://api.groq.com/openai/v1/chat/completions",
                    p.getString("groq_key", "").trim(), m.isEmpty() ? DEFAULT_GROQ_MODEL : m, prompt), "Groq");
            }
            case "openai": {
                String m = p.getString("openai_model", DEFAULT_OPENAI_MODEL).trim();
                return parse(callChatCompletions("https://api.openai.com/v1/chat/completions",
                    p.getString("openai_key", "").trim(), m.isEmpty() ? DEFAULT_OPENAI_MODEL : m, prompt), "ChatGPT");
            }
        }
        throw new Exception("unknown engine " + id);
    }

    public String spendLine() { return String.format("Claude: $%.2f of $%.2f used", spent(p), budget(p)); }

    private static String shortMsg(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 160 ? m.substring(0, 160) + "..." : m;
    }

    // ---------- Claude (official Java SDK) ----------
    private String callClaude(String key, String model, String prompt) {
        AnthropicClient client = AnthropicOkHttpClient.builder().apiKey(key).maxRetries(1).build();
        MessageCreateParams.Builder b = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .system(SYSTEM)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
            .addUserMessage(prompt);
        // Server-side refusal fallback for the models that support the "default" form.
        if (model.startsWith("claude-opus-5-5") || model.startsWith("claude-sonnet-5-5") || model.startsWith("claude-fable-5")) {
            b.putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01");
            b.putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }
        try {
            Message m = client.messages().create(b.build());
            // Add this call's real cost to the running total (budget check happens before the next call).
            double[] pr = price(model);
            double cost = (m.usage().inputTokens() * pr[0] + m.usage().outputTokens() * pr[1]) / 1_000_000.0;
            synchronized (AiClient.class) { p.edit().putFloat("claude_spent_usd", (float) (spent(p) + cost)).apply(); }
            if (m.stopReason().isPresent() && m.stopReason().get().equals(StopReason.REFUSAL))
                throw new RuntimeException("Claude declined this one");
            return m.content().stream().flatMap(c -> c.text().stream()).map(TextBlock::text).collect(Collectors.joining());
        } catch (AnthropicServiceException e) {
            // Credit used up shows as a 400 "credit balance is too low"; bad key as 401. Either way we fall through to Gemini.
            throw new RuntimeException("HTTP " + e.statusCode() + " " + e.getMessage(), e);
        } finally {
            client.close();
        }
    }

    // ---------- Gemini / OpenAI (plain HTTPS) ----------
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build();
    private static final MediaType JSON = MediaType.get("application/json");

    private String post(Request.Builder rb, JSONObject body) throws Exception {
        try (Response r = HTTP.newCall(rb.post(RequestBody.create(body.toString(), JSON)).build()).execute()) {
            String s = r.body() == null ? "" : r.body().string();
            if (!r.isSuccessful()) throw new Exception("HTTP " + r.code() + " " + s);
            return s;
        }
    }

    private String callGemini(String key, String prompt) throws Exception {
        String model = p.getString("gemini_model", DEFAULT_GEMINI_MODEL).trim();
        if (model.isEmpty()) model = DEFAULT_GEMINI_MODEL;
        JSONObject body = new JSONObject()
            .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", SYSTEM))))
            .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
            .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        String s = post(new Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent")
            .header("x-goog-api-key", key), body);
        return new JSONObject(s).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
    }

    /** OpenAI-style chat completions; Groq uses the same format. */
    private String callChatCompletions(String url, String key, String model, String prompt) throws Exception {
        JSONObject body = new JSONObject().put("model", model)
            .put("response_format", new JSONObject().put("type", "json_object"))
            .put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                .put(new JSONObject().put("role", "user").put("content", prompt)));
        String s = post(new Request.Builder().url(url).header("Authorization", "Bearer " + key), body);
        return new JSONObject(s).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }

    // ---------- parse the JSON reply ----------
    static Result parse(String raw, String provider) throws Exception {
        int a = raw.indexOf('{'), z = raw.lastIndexOf('}');
        if (a < 0 || z <= a) throw new Exception("reply wasn't JSON");
        JSONObject o = new JSONObject(raw.substring(a, z + 1));
        Result r = new Result();
        r.provider = provider;
        r.vibe = o.optString("vibe", "");
        r.tip = o.optString("tip", "");
        r.interest = o.optInt("interest", -1);
        r.best = o.optInt("best", 0);
        JSONArray arr = o.getJSONArray("openers");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.getJSONObject(i);
            Opener op = new Opener();
            op.target = x.optString("target", "photo");
            op.text = Prompts.tidy(x.optString("text", ""));
            op.why = x.optString("why", "");
            op.provider = provider;
            op.style = x.optString("style", "");
            if (!op.text.isEmpty()) r.openers.add(op);
        }
        if (r.openers.isEmpty()) throw new Exception("no openers in reply");
        return r;
    }
}

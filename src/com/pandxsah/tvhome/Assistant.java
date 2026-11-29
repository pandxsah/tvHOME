package com.pandxsah.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The phone remote's assistant (idea from Couch TV's Ask, MIT): "put on Bluey", "open YouTube",
 * "turn it down". It runs on an API key the owner types on the phone remote (admin), stored only on
 * this TV and never shown again: Anthropic (Claude), or any OpenAI-compatible service (OpenAI, Gemini's
 * OpenAI endpoint, OpenRouter, or a model on a computer at home). Each question costs a little on that
 * key. The model only gets a few tools: find, play, open an app, press keys, change the volume.
 * Blocking: call from a worker thread.
 */
final class Assistant {
    private Assistant() { }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("assistant_secret", 0); }

    static boolean configured(Context c) { return !prefs(c).getString("key", "").isEmpty() || prefs(c).getString("provider", "").equals("local"); }

    /** {provider: anthropic|openai|local, key, model, url}. Empty key keeps the saved one. */
    static JSONObject configure(Context c, JSONObject j) {
        String provider = j.optString("provider", "anthropic");
        if (!provider.equals("anthropic") && !provider.equals("openai") && !provider.equals("local") && !provider.equals("off"))
            throw new IllegalArgumentException("Pick a service");
        if (provider.equals("off")) { prefs(c).edit().clear().apply(); return state(c); }
        String key = j.optString("key").trim(), model = j.optString("model").trim(), url = j.optString("url").trim();
        if (key.length() > 400 || model.length() > 100 || url.length() > 300) throw new IllegalArgumentException("Too long");
        if (!url.isEmpty() && !(url.startsWith("https://") || url.startsWith("http://"))) throw new IllegalArgumentException("The address starts with https://");
        if (provider.equals("local") && url.isEmpty()) throw new IllegalArgumentException("Give the model's address, for example http://192.168.1.20:11434/v1");
        SharedPreferences.Editor e = prefs(c).edit().putString("provider", provider).putString("model", model).putString("url", url);
        if (!key.isEmpty()) e.putString("key", key);
        e.apply();
        if (!provider.equals("local") && prefs(c).getString("key", "").isEmpty()) throw new IllegalArgumentException("Paste your API key");
        return state(c);
    }

    static JSONObject state(Context c) {
        SharedPreferences p = prefs(c);
        try {
            return new JSONObject().put("provider", p.getString("provider", "")).put("model", p.getString("model", ""))
                    .put("url", p.getString("url", "")).put("hasKey", !p.getString("key", "").isEmpty());
        } catch (Exception e) { return new JSONObject(); }
    }

    private static final String SYSTEM = "You control a TV in India running the TV Home launcher, from a request typed on a phone. "
            + "Use the tools to do what is asked, then answer in one short sentence. To play a show or film, call play with its title "
            + "(and the app if the person named one). To open an app, call open_app. For volume use volume. If unsure which show, call find "
            + "and ask which one. Never invent results.";

    private static JSONArray tools() throws Exception {
        return new JSONArray()
                .put(tool("play", "Find a show or film and open it in an installed app.",
                        new JSONObject().put("title", str("Title")).put("app", str("App name, optional")), "title"))
                .put(tool("find", "Look up a title and list where it streams, without playing.",
                        new JSONObject().put("title", str("Title")), "title"))
                .put(tool("open_app", "Open an installed TV app by name.", new JSONObject().put("name", str("App name")), "name"))
                .put(tool("volume", "Change the TV volume.", new JSONObject().put("direction",
                        new JSONObject().put("type", "string").put("enum", new JSONArray().put("up").put("down").put("mute"))).put("steps",
                        new JSONObject().put("type", "integer")), "direction"))
                .put(tool("keys", "Press remote keys in order: up, down, left, right, ok, back, playpause, home.",
                        new JSONObject().put("keys", str("Comma separated keys")), "keys"));
    }

    private static JSONObject str(String d) throws Exception { return new JSONObject().put("type", "string").put("description", d); }

    private static JSONObject tool(String name, String desc, JSONObject props, String required) throws Exception {
        return new JSONObject().put("name", name).put("description", desc).put("input_schema",
                new JSONObject().put("type", "object").put("properties", props).put("required", new JSONArray().put(required)));
    }

    /** Runs one tool call and returns what happened, for the model. */
    private static String run(Context c, String session, String name, JSONObject in) {
        try {
            if (KidsMode.active(c) && !name.equals("volume")) return "Kids mode is on: only volume is allowed";
            switch (name) {
                case "play": return PhoneFinder.playByName(c, session, in.optString("title"), in.optString("app"));
                case "find": {
                    JSONArray ts = PhoneFinder.find(c, session, in.optString("title")).getJSONArray("titles");
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < ts.length() && i < 5; i++) {
                        JSONObject t = ts.getJSONObject(i);
                        sb.append(t.optString("title")).append(" (").append(t.optString("year")).append("): ");
                        JSONArray os = t.getJSONArray("offers");
                        for (int k = 0; k < os.length(); k++) sb.append(k > 0 ? ", " : "").append(os.getJSONObject(k).optString("service"))
                                .append(os.getJSONObject(k).optBoolean("installed") ? "" : " (not installed)");
                        sb.append("\n");
                    }
                    return sb.length() == 0 ? "Nothing found" : sb.toString();
                }
                case "open_app": {
                    String pkg = appByName(c, in.optString("name"));
                    if (pkg == null) return "No installed app called " + in.optString("name");
                    String err = PhoneRemote.runCommand(c, "launch", pkg, "");
                    if (err != null) {
                        Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
                        if (i == null || !Suggestions.start(c, i)) return err;
                    }
                    return "Opened " + in.optString("name");
                }
                case "volume": {
                    String d = in.optString("direction");
                    String cmd = d.equals("up") ? "volup" : d.equals("down") ? "voldown" : "mute";
                    int n = d.equals("mute") ? 1 : Math.max(1, Math.min(10, in.optInt("steps", 2)));
                    for (int k = 0; k < n; k++) { String err = PhoneRemote.runCommand(c, cmd, "", ""); if (err != null) return err; }
                    return "Volume " + d;
                }
                case "keys": {
                    for (String k : in.optString("keys").split(",")) {
                        String key = k.trim();
                        if (key.isEmpty()) continue;
                        String err = PhoneRemote.runCommand(c, key, "", "");
                        if (err != null) return err;
                        Thread.sleep(150);
                    }
                    return "Pressed";
                }
                default: return "Unknown tool";
            }
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (Exception e) {
            return "Failed: " + e.getMessage();
        }
    }

    static String appByName(Context c, String name) {
        String want = Search.norm(name);
        if (want.length() < 2) return null;
        PackageManager pm = c.getPackageManager();
        String partial = null;
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)) {
            String label = Search.norm(r.loadLabel(pm).toString());
            if (label.equals(want)) return r.activityInfo.packageName;
            if (partial == null && (label.contains(want) || want.contains(label))) partial = r.activityInfo.packageName;
        }
        return partial;
    }

    /** POST /ask {text}: {answer, did:[...]}. */
    static JSONObject ask(Context c, String session, String text) throws Exception {
        if (!configured(c)) throw new IllegalArgumentException("Set up the assistant first: phone remote, Assistant, Settings");
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("Type what you'd like");
        if (text.length() > 500) text = text.substring(0, 500);
        String provider = prefs(c).getString("provider", "anthropic");
        JSONArray did = new JSONArray();
        String answer = provider.equals("anthropic") ? anthropic(c, session, text, did) : openai(c, session, text, did);
        return new JSONObject().put("answer", answer).put("did", did);
    }

    // ------------------------------------------------------------------ Anthropic Messages API

    private static String anthropic(Context c, String session, String text, JSONArray did) throws Exception {
        SharedPreferences p = prefs(c);
        String url = p.getString("url", "");
        if (url.isEmpty()) url = "https://api.anthropic.com";
        String model = p.getString("model", "");
        if (model.isEmpty()) model = "claude-haiku-5-5";
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", text));
        for (int step = 0; step < 5; step++) {
            JSONObject body = new JSONObject().put("model", model).put("max_tokens", 400).put("system", SYSTEM)
                    .put("tools", tools()).put("messages", messages);
            JSONObject res = post(url.replaceAll("/+$", "") + "/v1/messages", body,
                    new String[]{"x-api-key", p.getString("key", ""), "anthropic-version", "2023-06-01"});
            JSONArray content = res.getJSONArray("content");
            messages.put(new JSONObject().put("role", "assistant").put("content", content));
            JSONArray results = new JSONArray();
            StringBuilder said = new StringBuilder();
            for (int i = 0; i < content.length(); i++) {
                JSONObject b = content.getJSONObject(i);
                if ("text".equals(b.optString("type"))) said.append(b.optString("text"));
                if ("tool_use".equals(b.optString("type"))) {
                    String out = run(c, session, b.optString("name"), b.optJSONObject("input") == null ? new JSONObject() : b.getJSONObject("input"));
                    did.put(b.optString("name") + ": " + out);
                    results.put(new JSONObject().put("type", "tool_result").put("tool_use_id", b.optString("id")).put("content", out));
                }
            }
            if (results.length() == 0 || !"tool_use".equals(res.optString("stop_reason"))) return said.toString().trim();
            messages.put(new JSONObject().put("role", "user").put("content", results));
        }
        return "Done";
    }

    // ------------------------------------------------------------------ OpenAI-compatible chat completions

    private static String openai(Context c, String session, String text, JSONArray did) throws Exception {
        SharedPreferences p = prefs(c);
        String url = p.getString("url", "");
        if (url.isEmpty()) url = "https://api.openai.com/v1";
        String model = p.getString("model", "");
        if (model.isEmpty()) model = "gpt-4o-mini";
        JSONArray fns = new JSONArray(), ts = tools();
        for (int i = 0; i < ts.length(); i++) {
            JSONObject t = ts.getJSONObject(i);
            fns.put(new JSONObject().put("type", "function").put("function", new JSONObject().put("name", t.getString("name"))
                    .put("description", t.getString("description")).put("parameters", t.getJSONObject("input_schema"))));
        }
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "system").put("content", SYSTEM))
                .put(new JSONObject().put("role", "user").put("content", text));
        String key = p.getString("key", "");
        for (int step = 0; step < 5; step++) {
            JSONObject body = new JSONObject().put("model", model).put("messages", messages).put("tools", fns);
            JSONObject res = post(url.replaceAll("/+$", "") + "/chat/completions", body,
                    key.isEmpty() ? new String[0] : new String[]{"Authorization", "Bearer " + key});
            JSONObject msg = res.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            messages.put(msg);
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls == null || calls.length() == 0) return msg.optString("content", "Done").trim();
            for (int i = 0; i < calls.length(); i++) {
                JSONObject call = calls.getJSONObject(i), fn = call.getJSONObject("function");
                JSONObject args;
                try { args = new JSONObject(fn.optString("arguments", "{}")); } catch (Exception e) { args = new JSONObject(); }
                String out = run(c, session, fn.optString("name"), args);
                did.put(fn.optString("name") + ": " + out);
                messages.put(new JSONObject().put("role", "tool").put("tool_call_id", call.optString("id")).put("content", out));
            }
        }
        return "Done";
    }

    private static JSONObject post(String url, JSONObject body, String[] headers) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setConnectTimeout(8000);
            con.setReadTimeout(45000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            for (int k = 0; k + 1 < headers.length; k += 2) con.setRequestProperty(headers[k], headers[k + 1]);
            OutputStream os = con.getOutputStream();
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.close();
            int code = con.getResponseCode();
            String text = readAll(code / 100 == 2 ? con.getInputStream() : con.getErrorStream());
            if (code / 100 != 2) throw new Exception(errorLine(code, text));
            return new JSONObject(text);
        } finally {
            con.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) != -1 && bytes.size() < (1 << 20)) bytes.write(b, 0, n);
        } finally {
            in.close();
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String errorLine(int code, String text) {
        String msg = text;
        try {
            JSONObject err = new JSONObject(text).optJSONObject("error");
            if (err != null) msg = err.optString("message", text);
        } catch (Exception ignored) {
        }
        if (msg.length() > 160) msg = msg.substring(0, 160);
        return (code == 401 ? "the API key was refused" : "HTTP " + code) + ": " + msg;
    }
}

package dev.couchtv.ontv.extras;
import org.json.*;
/** Provider parsing kept separate from UI for fixture tests. */
final class SportsFeed {
    static String parse(String sport, JSONObject json) throws Exception {
        StringBuilder out = new StringBuilder();
        if (sport.equals("cricket") && !"success".equals(json.optString("status"))) throw new Exception("Provider rejected request");
        JSONArray matches = json.optJSONArray(sport.equals("cricket") ? "data" : "matches");
        if (matches == null) throw new Exception("Invalid provider response");
        for (int i = 0; i < Math.min(matches.length(), 100); i++) {
            JSONObject m = matches.getJSONObject(i);
            if (sport.equals("cricket")) {
                out.append(m.optString("name", "Cricket")).append(" · ").append(m.optString("status", "Scheduled"));
                JSONArray scores = m.optJSONArray("score");
                if (scores != null) for (int s = 0; s < scores.length(); s++) {
                    JSONObject score = scores.getJSONObject(s);
                    out.append(" · ").append(score.optInt("r")).append('/').append(score.optInt("w"))
                            .append(" (").append(score.optDouble("o")).append(")");
                }
            } else {
                out.append(m.getJSONObject("homeTeam").optString("shortName", "Home")).append(" v ")
                        .append(m.getJSONObject("awayTeam").optString("shortName", "Away"));
                JSONObject score = m.optJSONObject("score");
                JSONObject full = score == null ? null : score.optJSONObject("fullTime");
                if (full != null && !full.isNull("home")) out.append(' ').append(full.optInt("home")).append(':').append(full.optInt("away"));
                out.append(" · ").append(m.optString("status")).append(" · ").append(m.optString("utcDate"));
            }
            out.append('\n');
        }
        return out.length() == 0 ? "No fixtures returned by this provider.\n" : out.toString();
    }

}

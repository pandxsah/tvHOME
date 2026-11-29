package com.pandxsah.tvhome;

import android.content.*;
import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class BackupTests {
    private static int assertions;
    static void check(boolean ok, String message) { assertions++; if (!ok) throw new AssertionError(message); }
    interface Action { void run() throws Exception; }
    static void rejects(Action action, String reason) throws Exception {
        try { action.run(); } catch (Exception expected) { assertions++; return; }
        throw new AssertionError(reason);
    }
    static class Prefs implements SharedPreferences {
        final Map<String,Object> data = new LinkedHashMap<>();
        boolean failOnce;
        public Map<String,?> getAll() { return new LinkedHashMap<>(data); }
        public Editor edit() { return new Editor() {
            final Map<String,Object> changes = new LinkedHashMap<>();
            public Editor putBoolean(String k, boolean v) { changes.put(k,v); return this; }
            public Editor putInt(String k, int v) { changes.put(k,v); return this; }
            public Editor putLong(String k, long v) { changes.put(k,v); return this; }
            public Editor putFloat(String k, float v) { changes.put(k,v); return this; }
            public Editor putString(String k, String v) { changes.put(k,v); return this; }
            public Editor putStringSet(String k, Set<String> v) { changes.put(k,v); return this; }
            public Editor remove(String k) { changes.put(k,null); return this; }
            public boolean commit() {
                // Android updates memory even when the eventual disk commit reports failure.
                for (Map.Entry<String,Object> e:changes.entrySet()) {
                    if (e.getValue() == null) data.remove(e.getKey()); else data.put(e.getKey(),e.getValue());
                }
                if (failOnce) { failOnce=false; return false; } return true;
            }
        }; }
    }
    static final class FakeContext extends Context {
        final Map<String,Prefs> files = new HashMap<>();
        final File root;
        FakeContext() throws Exception { root=Files.createTempDirectory(Paths.get("build/tests"), "backup-").toFile().getAbsoluteFile(); }
        public File getFilesDir() { return root; }
        public Prefs getSharedPreferences(String n,int m) { return files.computeIfAbsent(n,k->new Prefs()); }
    }
    static JSONObject entry(String type,Object value) throws Exception { return new JSONObject().put("t",type).put("v",value); }
    static String legacy(JSONObject prefs) throws Exception {
        return new JSONObject().put("format",SettingsBackup.LEGACY_FORMAT).put("version",1).put("prefs",prefs).toString();
    }
    public static void main(String[] args) throws Exception {
        FakeContext c=new FakeContext();
        Prefs home=c.getSharedPreferences("home",0), settings=c.getSharedPreferences("settings",0);
        home.data.put("order","netflix,spotify"); home.data.put("size",42);
        home.data.put("enabled",true); home.data.put("long",12345678900L);
        home.data.put("float",1.25f); home.data.put("hidden",new LinkedHashSet<>(Arrays.asList("a","b")));
        settings.data.put("look","scenes"); settings.data.put("tmdb_token","DUMMY_PRIVATE_123");
        c.getSharedPreferences("present_pairing",0).data.put("admin_tokens","DUMMY_PAIRING_456");
        c.getSharedPreferences("phone_remote",0).data.put("enabled",true);
        c.getSharedPreferences("sports_credentials",0).data.put("cricket_key","DUMMY_SPORTS_789");
        String backup=SettingsBackup.build(c);
        check(!backup.contains("DUMMY_"),"Secret value exported");
        check(!backup.contains("phone_remote"),"Remote exposure state exported");
        home.data.put("order","changed");
        check(SettingsBackup.restore(c,backup),"Round trip failed");
        check(home.data.get("order").equals("netflix,spotify"),"Order lost");
        check(home.data.get("hidden").equals(new LinkedHashSet<>(Arrays.asList("a","b"))),"Set lost");
        check(settings.data.get("tmdb_token").equals("DUMMY_PRIVATE_123"),"Existing credential overwritten");
        rejects(()->SettingsBackup.validate(backup.replace("netflix,spotify","tampered")),"Tampering accepted");
        JSONObject noChecksum=new JSONObject(backup); noChecksum.remove("checksum");
        rejects(()->SettingsBackup.validate(noChecksum.toString()),"Missing checksum accepted");
        rejects(()->SettingsBackup.validate("{"),"Truncated JSON accepted");
        JSONObject future=new JSONObject(backup).put("version",99);
        rejects(()->SettingsBackup.validate(future.toString()),"Future version accepted");
        JSONObject injected=new JSONObject().put("present_pairing",new JSONObject().put("admin_tokens",entry("string","EVIL")))
                .put("settings",new JSONObject().put("tmdb_token",entry("string","EVIL")).put("look",entry("string","classic")));
        SettingsBackup.restore(c,legacy(injected));
        check(settings.data.get("look").equals("classic"),"Legacy allowed setting lost");
        check(settings.data.get("tmdb_token").equals("DUMMY_PRIVATE_123"),"Legacy credential injection");
        check(c.getSharedPreferences("present_pairing",0).data.get("admin_tokens").equals("DUMMY_PAIRING_456"),"Pairing injection");
        rejects(()->SettingsBackup.validate(legacy(new JSONObject().put("home",new JSONObject().put("x",entry("int",1.5))))),"Fractional integer accepted");
        rejects(()->SettingsBackup.validate(legacy(new JSONObject().put("home",new JSONObject().put("x",entry("string",false))))),"Non-text accepted");
        rejects(()->SettingsBackup.validate(legacy(new JSONObject().put("home",new JSONObject().put("x",entry("set",1))))),"Malformed set accepted");
        Map<String,?> beforeHome=home.getAll(), beforeSettings=settings.getAll();
        settings.failOnce=true;
        rejects(()->SettingsBackup.restore(c,backup),"Write failure ignored");
        check(home.getAll().equals(beforeHome),"Previous successful file not rolled back");
        check(settings.getAll().equals(beforeSettings),"Failed file's in-memory values not rolled back");
        check(!new File(c.root,"restore-pending.json").exists(),"Successful rollback left journal");
        // Simulate process death after a partial write by leaving the pre-restore undo journal.
        JSONObject journal=new JSONObject().put("home",new JSONObject().put("order",entry("string","before-crash")));
        Files.write(new File(c.root,"restore-pending.json").toPath(),journal.toString().getBytes("UTF-8"));
        home.data.put("order","partial-after-crash");
        SettingsBackup.recoverPending(c);
        check(home.data.get("order").equals("before-crash"),"Interrupted restore not recovered");
        check(!new File(c.root,"restore-pending.json").exists(),"Recovery journal not cleared");
        home.data.put("order","original-layout");
        SettingsBackup.beginHomeEdit(c,"home","home_dashboard_prefs");
        home.data.put("order","partially-saved-layout");
        SettingsBackup.finishHomeEdit(c,false);
        check(home.data.get("order").equals("original-layout"),"Home editor rollback failed");
        SettingsBackup.beginHomeEdit(c,"home","home_dashboard_prefs");
        home.data.put("order","saved-layout");
        SettingsBackup.finishHomeEdit(c,true);
        SettingsBackup.recoverPending(c);
        check(home.data.get("order").equals("saved-layout"),"Successful editor save rolled back");
        check(VersionOrder.compareVersions("1.5.0-rc2","1.5.0")<0,"RC sorts above final");
        check(VersionOrder.compareVersions("1.5.0-rc10","1.5.0-rc2")>0,"RC numeric ordering");
        check(VersionOrder.compareVersions("1.4.2","1.5.0-rc1")<0,"Old stable sorts above RC");
        check(VersionOrder.compareVersions("1.5.0","1.5") == 0,"Equivalent version differs");
        JSONObject cricket=new JSONObject().put("status","success").put("data",new JSONArray().put(new JSONObject()
                .put("name","India v Australia").put("status","India won").put("score",new JSONArray()
                        .put(new JSONObject().put("r",190).put("w",7).put("o",20)))));
        check(SportsFeed.parse("cricket",cricket).contains("190/7"),"Cricket score parsing");
        JSONObject football=new JSONObject().put("matches",new JSONArray().put(new JSONObject()
                .put("homeTeam",new JSONObject().put("shortName","Arsenal"))
                .put("awayTeam",new JSONObject().put("shortName","Chelsea"))
                .put("score",new JSONObject().put("fullTime",new JSONObject().put("home",2).put("away",1)))
                .put("status","FINISHED").put("utcDate","2026-11-15T12:00:00Z")));
        check(SportsFeed.parse("football",football).contains("Arsenal v Chelsea 2:1"),"Football score parsing");
        rejects(()->SportsFeed.parse("cricket",new JSONObject().put("status","failure")),"Provider failure accepted");
        rejects(()->SportsFeed.parse("football",new JSONObject()),"Malformed football accepted");
        System.out.println("PASS: "+assertions+" assertions (backup execution and version ordering; Android APIs use host doubles)");
    }
}

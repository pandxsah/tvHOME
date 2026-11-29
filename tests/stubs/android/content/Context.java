package android.content;
public abstract class Context {
    public static final int MODE_PRIVATE = 0;
    public abstract SharedPreferences getSharedPreferences(String n, int mode);
    public abstract java.io.File getFilesDir();
    public String getPackageName() { return "com.pandxsah.tvhome"; }
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        android.content.pm.ApplicationInfo info = new android.content.pm.ApplicationInfo();
        info.dataDir = getFilesDir().getParent(); return info;
    }
    public android.content.pm.PackageManager getPackageManager() { return new android.content.pm.PackageManager(); }
}

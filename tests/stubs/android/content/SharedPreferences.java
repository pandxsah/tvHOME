package android.content;
import java.util.Map;
import java.util.Set;
public interface SharedPreferences {
    Map<String, ?> getAll();
    Editor edit();
    interface Editor {
        Editor putBoolean(String k, boolean v); Editor putInt(String k, int v);
        Editor putLong(String k, long v); Editor putFloat(String k, float v);
        Editor putString(String k, String v); Editor putStringSet(String k, Set<String> v);
        Editor remove(String k); boolean commit();
    }
}

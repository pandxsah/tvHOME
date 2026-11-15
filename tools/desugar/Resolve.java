import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Resolve {
    static Map<String, ClassNode> app = new HashMap<>();
    public static void main(String[] a) throws Exception {
        List<Path> fs;
        try (Stream<Path> s = Files.walk(Paths.get(a[0]))) { fs = s.filter(p -> p.toString().endsWith(".class")).collect(Collectors.toList()); }
        for (Path p : fs) { ClassNode cn = new ClassNode(); new ClassReader(Files.readAllBytes(p)).accept(cn, ClassReader.SKIP_CODE); app.put(cn.name, cn); }
        int bad = 0, calls = 0;
        for (Path p : fs) {
            ClassNode cn = new ClassNode(); new ClassReader(Files.readAllBytes(p)).accept(cn, 0);
            for (MethodNode mn : cn.methods) for (AbstractInsnNode in : mn.instructions) {
                if (!(in instanceof MethodInsnNode)) continue;
                MethodInsnNode m = (MethodInsnNode) in;
                if (!app.containsKey(m.owner)) continue;       // android/java classes: skip
                calls++;
                MethodNode t = find(m.owner, m.name, m.desc);
                if (t == null && inheritsFramework(m.owner)) continue;
                if (t == null) { bad++; if (bad < 15) System.out.println("MISSING " + cn.name + "." + mn.name + " -> " + m.owner + "." + m.name + m.desc); continue; }
                boolean priv = (t.access & Opcodes.ACC_PRIVATE) != 0;
                if (priv && !m.owner.equals(cn.name)) { bad++; if (bad < 15) System.out.println("PRIVATE " + cn.name + "." + mn.name + " -> " + m.owner + "." + m.name + m.desc); }
                if (!priv && (t.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0) {
                    String pk1 = cn.name.substring(0, cn.name.lastIndexOf('/') + 1), pk2 = m.owner.substring(0, m.owner.lastIndexOf('/') + 1);
                    if (!pk1.equals(pk2)) { bad++; if (bad < 15) System.out.println("PKGPRIVATE " + cn.name + " -> " + m.owner + "." + m.name); }
                }
                if (m.getOpcode() == Opcodes.INVOKESPECIAL && !m.name.equals("<init>") && m.owner.equals(cn.name) && (t.access & Opcodes.ACC_PRIVATE) == 0) { bad++; if (bad < 15) System.out.println("SPECIAL-ON-NONPRIVATE " + cn.name + "." + mn.name + " -> " + m.name); }
                boolean isStatic = (t.access & Opcodes.ACC_STATIC) != 0;
                if (isStatic != (m.getOpcode() == Opcodes.INVOKESTATIC)) { bad++; if (bad < 15) System.out.println("STATICMISMATCH " + cn.name + "." + mn.name + " -> " + m.owner + "." + m.name + " op=" + m.getOpcode()); }
            }
        }
        System.out.println("app-internal calls checked " + calls + ", problems " + bad);
    }
    static boolean inheritsFramework(String owner) {
        ClassNode c = app.get(owner);
        while (c != null) {
            if (c.superName != null && !app.containsKey(c.superName) && !c.superName.equals("java/lang/Object")) return true;
            for (String i : c.interfaces) if (!app.containsKey(i)) return true;
            c = c.superName != null ? app.get(c.superName) : null;
        }
        return false;
    }
    static MethodNode find(String owner, String n, String d) {
        ClassNode c = app.get(owner);
        while (c != null) {
            if (c.superName != null && !app.containsKey(c.superName) && !c.superName.equals("java/lang/Object")) { /* framework parent: may supply the method */ }
            for (MethodNode m : c.methods) if (m.name.equals(n) && m.desc.equals(d)) return m;
            for (String i : c.interfaces) { MethodNode r = app.containsKey(i) ? find(i, n, d) : null; if (r != null) return r; }
            c = c.superName != null ? app.get(c.superName) : null;
        }
        return null;
    }
}

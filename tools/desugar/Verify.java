import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Verify {
    public static void main(String[] a) throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.walk(Paths.get(a[0]))) { files = s.filter(p -> p.toString().endsWith(".class")).collect(Collectors.toList()); }
        int classes = 0, methods = 0, bad = 0, gen = 0;
        for (Path p : files) {
            ClassNode cn = new ClassNode();
            new ClassReader(Files.readAllBytes(p)).accept(cn, 0);
            classes++;
            if (cn.name.contains("$$Lambda$")) gen++;
            for (MethodNode mn : cn.methods) {
                if (mn.instructions.size() == 0) continue;
                methods++;
                try {
                    new Analyzer<BasicValue>(new BasicVerifier()).analyze(cn.name, mn);
                } catch (AnalyzerException e) {
                    bad++;
                    if (bad <= 8) System.out.println("PROBLEM " + cn.name + "." + mn.name + mn.desc + " : " + e.getMessage());
                }
            }
        }
        System.out.println("classes " + classes + " (generated lambda classes " + gen + "), methods checked " + methods + ", problems " + bad);
    }
}

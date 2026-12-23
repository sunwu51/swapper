package w.core.model;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LineNumberNode;
import w.Global;
import w.web.message.DecompileMessage;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Collections;

public class DecompileTransformerTest {
    @Test
    public void decompileShouldReturnMappingAndInvocationSites() throws Exception {
        DecompileMessage message = new DecompileMessage();
        message.setClassName(SimpleDecompileTarget.class.getName());
        DecompileTransformer transformer = new DecompileTransformer(message);
        byte[] bytecode = classBytes(SimpleDecompileTarget.class);
        transformer.relatedClassesCtx.get().put(SimpleDecompileTarget.class.getName(), bytecode);
        Global.allLoadedClasses.put(SimpleDecompileTarget.class.getName(),
                Collections.<Class<?>>singleton(SimpleDecompileTarget.class));

        try {
            transformer.transform(bytecode);
        } finally {
            Global.allLoadedClasses.remove(SimpleDecompileTarget.class.getName());
        }

        DecompileResult result = transformer.getDecompileResult();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.getSource().contains("class SimpleDecompileTarget"));
        Assertions.assertNotNull(result.getLineMapping());
        Assertions.assertTrue(result.getLineMapping().length > 0);
        Assertions.assertTrue(result.getInvocations().stream().anyMatch(site ->
                "normalize".equals(site.getOuterMethod())
                        && "trim".equals(site.getName())
                        && "java.lang.String".equals(site.getOwner())
                        && site.getDecompiledLine() != null));
    }

    @Test
    void adviceCallsHaveIndependentLocations() {
        byte[] bytes = new ByteBuddy().redefine(AdviceTarget.class)
                .visit(Advice.to(Entry.class).on(ElementMatchers.named("single").or(ElementMatchers.named("multi"))))
                .make().getBytes();
        DecompileResult result = inspect(bytes, null);
        for (String method : new String[]{"single", "multi"}) {
            DecompileResult.InvocationSite injected = call(result, method, "touch");
            DecompileResult.InvocationSite business = call(result, method, "single".equals(method) ? "save" : "load");
            Assertions.assertEquals(business.getOriginalLine(), injected.getOriginalLine());
            Assertions.assertTrue(injected.getOriginalLine() > 0);
            Assertions.assertNotEquals(injected.getDecompiledLine(), business.getDecompiledLine());
        }
        call(result, "multi", "save");
    }

    @Test
    void sameLineAcrossClassesAndMissingDebugInfo() throws Exception {
        byte[] outer = withLine(AdviceTarget.class, 4242);
        DecompileResult result = inspect(outer, withLine(AdviceTarget.Inner.class, 4242));
        Assertions.assertEquals(4242, call(result, "single", "save").getOriginalLine());
        Assertions.assertEquals(4242, call(result, "multi", "load").getOriginalLine());
        Assertions.assertEquals(AdviceTarget.Inner.class.getName(), call(result, "nested", "trim").getDeclaringClass());
        Assertions.assertTrue(result.getSourceLines().stream().anyMatch(group ->
                group.getDeclaringClass().equals(AdviceTarget.Inner.class.getName())
                && group.getMethod().equals("nested") && group.getOriginalLine() == 4242));
        Assertions.assertTrue(result.getSourceLines().stream().anyMatch(group ->
                group.getMethod().equals("multi") && group.getDecompiledLines().size() >= 2));
        for (int i = 0; i < result.getLineMapping().length; i += 2) {
            Assertions.assertEquals(4242, result.getLineMapping()[i]);
        }
        result = inspect(withLine(AdviceTarget.class, -1), null);
        Assertions.assertEquals(-1, call(result, "single", "save").getOriginalLine());
        Assertions.assertEquals(0, result.getLineMapping().length);
        Assertions.assertTrue(result.getSourceLines().isEmpty());
    }

    @Test
    void numberingOverflowFallsBackForTheEntireBatch() throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes(AdviceTarget.class)).accept(node, 0);
        for (int i = 0; i < 33000; i++) {
            node.methods.get(1).instructions.insert(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.NOP));
        }
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        java.util.Map<String, byte[]> batch = new java.util.HashMap<>();
        batch.put("Outer", writer.toByteArray());
        batch.put("Outer$Inner", writer.toByteArray());
        Assertions.assertSame(batch, InspectionLines.prepare(batch).classes);
    }

    private byte[] withLine(Class<?> type, int number) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes(type)).accept(node, number < 0 ? ClassReader.SKIP_DEBUG : 0);
        node.methods.forEach(method -> method.instructions.forEach(insn -> {
            if (insn instanceof LineNumberNode) {
                ((LineNumberNode) insn).line = number;
            }
        }));
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private DecompileResult inspect(byte[] bytes, byte[] inner) {
        byte[] snapshot = bytes.clone();
        DecompileMessage message = new DecompileMessage();
        message.setClassName(AdviceTarget.class.getName());
        DecompileTransformer transformer = new DecompileTransformer(message);
        transformer.relatedClassesCtx.get().put(AdviceTarget.class.getName(), bytes);
        if (inner != null) {
            transformer.relatedClassesCtx.get().put(AdviceTarget.Inner.class.getName(), inner);
        }
        try {
            Assertions.assertSame(bytes, transformer.transform(bytes));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        Assertions.assertArrayEquals(snapshot, bytes);
        return transformer.getDecompileResult();
    }

    private DecompileResult.InvocationSite call(DecompileResult result, String method, String name) {
        DecompileResult.InvocationSite site = result.getInvocations().stream()
                .filter(s -> method.equals(s.getOuterMethod()) && name.equals(s.getName())).findFirst().get();
        Assertions.assertNotNull(site.getDecompiledLine(), result.getSource());
        Assertions.assertTrue(result.getSource().split("\\r?\\n")[site.getDecompiledLine() - 1].contains(name + "("),
                site + " in " + result.getSource());
        return site;
    }

    public static class Entry {
        @Advice.OnMethodEnter
        public static void enter() {
            AdviceTarget.touch();
        }
    }

    private byte[] classBytes(Class<?> type) throws Exception {
        String resource = "/" + type.getName().replace('.', '/') + ".class";
        try (InputStream in = type.getResourceAsStream(resource);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Assertions.assertNotNull(in);
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}

class SimpleDecompileTarget {
    String normalize(String value) {
        return value.trim();
    }
}

class AdviceTarget {
    void single() { save(); }
    void multi() {
        load();
        save();
    }
    static void touch() {}
    void save() {}
    void load() {}
    static class Inner {
        String nested(String value) {
            return value.trim();
        }
    }
}

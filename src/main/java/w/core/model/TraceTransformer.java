package w.core.model;

import java.io.InputStream;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.Data;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
import w.Global;
import w.core.asm.WAdviceAdapter;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.diagnostic.TraceConfig;
import w.web.message.TraceMessage;

import static org.objectweb.asm.Opcodes.ASM9;
import static org.objectweb.asm.Opcodes.ACC_SYNTHETIC;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.LLOAD;
import static org.objectweb.asm.Opcodes.NEW;

@Data
public class TraceTransformer extends BaseClassTransformer {

    public static ThreadLocal<Map<String, TraceCtx>> traceCtx = ThreadLocal.withInitial(HashMap::new);

    transient TraceMessage message;

    String method;

    int minCost;

    boolean ignoreZero;

    boolean includeNested;

    private final Map<String, Set<String>> targetMethods = new LinkedHashMap<>();

    public TraceTransformer(TraceMessage traceMessage) {
        this.message = traceMessage;
        this.className = traceMessage.getSignature().split("#")[0];
        this.method = traceMessage.getSignature().split("#")[1];
        this.traceId = traceMessage.getId();
        limitHits(traceMessage.getMaxHit());
        this.minCost = traceMessage.getMinCost();
        this.ignoreZero = traceMessage.isIgnoreZero();
        this.includeNested = traceMessage.isIncludeNested();
        addTargetMethod(this.className, this.method);
    }

    public TraceConfig config() {
        return new TraceConfig(uuid.toString(), traceId, className + "#" + method,
                minCost, ignoreZero);
    }

    @Override
    public byte[] transform(byte[] origin) throws Exception {
        return transform(origin, className);
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] origin) throws IllegalClassFormatException {
        if (className == null) {
            return origin;
        }
        className = className.replace("/", ".");
        if (targetMethods.containsKey(className) && matchesTargetLoader(loader)) {
            try {
                byte[] r = transform(origin, className);
                recordApplySuccess(loader, className);
                Global.info(className + " transformer " + uuid +  " added success <(^-^)>");
                return r;
            } catch (Throwable e) {
                recordApplyFailure(loader, className, e);
                Global.error(className + " transformer " + uuid + " added fail -(′д｀)-: ", e);
                CompletableFuture.runAsync(() -> Global.deleteTransformer(uuid));
            }
        }
        return null;
    }

    public Set<Class<?>> prepareNestedTargets(Set<Class<?>> rootClasses) {
        // Include lambda and anonymous-class methods compiled outside the root method.
        if (!includeNested) {
            return Collections.emptySet();
        }
        Set<Class<?>> nestedClasses = new LinkedHashSet<>();
        for (Class<?> rootClass : rootClasses) {
            collectNestedTargets(rootClass);
        }
        Set<String> extraClassNames = new HashSet<>(targetMethods.keySet());
        extraClassNames.remove(className);
        for (Class<?> rootClass : rootClasses) {
            ClassLoader loader = rootClass.getClassLoader();
            for (String extraClassName : extraClassNames) {
                try {
                    nestedClasses.add(Class.forName(extraClassName, false, loader));
                } catch (Throwable e) {
                    Global.debug("trace nested class not loaded: " + extraClassName + ", " + e.getMessage());
                }
            }
        }
        return nestedClasses;
    }

    private void collectNestedTargets(Class<?> rootClass) {
        String resourceName = rootClass.getName().replace('.', '/') + ".class";
        InputStream inputStream = null;
        try {
            ClassLoader loader = rootClass.getClassLoader();
            inputStream = loader == null
                    ? ClassLoader.getSystemResourceAsStream(resourceName)
                    : loader.getResourceAsStream(resourceName);
            if (inputStream == null) {
                return;
            }
            ClassReader classReader = new ClassReader(inputStream);
            classReader.accept(new ClassVisitor(ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (!Objects.equals(name, method)) {
                        return mv;
                    }
                    return new MethodVisitor(ASM9, mv) {
                        @Override
                        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
                            collectLambdaTarget(bootstrapMethodArguments);
                            super.visitInvokeDynamicInsn(name, descriptor, bootstrapMethodHandle, bootstrapMethodArguments);
                        }

                        @Override
                        public void visitTypeInsn(int opcode, String type) {
                            if (opcode == NEW && type != null) {
                                String nestedClassName = type.replace("/", ".");
                                if (nestedClassName.startsWith(className + "$")) {
                                    addAllMethodsTarget(nestedClassName);
                                }
                            }
                            super.visitTypeInsn(opcode, type);
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES);
        } catch (Throwable e) {
            Global.debug("trace collect nested targets error: " + rootClass.getName() + ", " + e.getMessage());
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void collectLambdaTarget(Object[] bootstrapMethodArguments) {
        if (bootstrapMethodArguments == null) {
            return;
        }
        for (Object bootstrapMethodArgument : bootstrapMethodArguments) {
            if (!(bootstrapMethodArgument instanceof Handle)) {
                continue;
            }
            Handle handle = (Handle) bootstrapMethodArgument;
            if (!handle.getName().startsWith("lambda$")) {
                continue;
            }
            addTargetMethod(handle.getOwner().replace("/", "."), handle.getName());
        }
    }

    private void addTargetMethod(String targetClassName, String targetMethod) {
        targetMethods.computeIfAbsent(targetClassName, k -> new LinkedHashSet<>()).add(targetMethod);
    }

    private void addAllMethodsTarget(String targetClassName) {
        targetMethods.computeIfAbsent(targetClassName, k -> new LinkedHashSet<>()).add("*");
    }

    public Map<String, Set<String>> getTargetMethods() {
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        targetMethods.forEach((key, value) -> copy.put(key, new LinkedHashSet<>(value)));
        return copy;
    }

    @Override
    public List<String> getExtraClassNames() {
        // These classes are also targets and must be considered when removing the transformer.
        List<String> extraClassNames = new ArrayList<>(targetMethods.keySet());
        extraClassNames.remove(className);
        return extraClassNames;
    }

    private byte[] transform(byte[] origin, String currentClassName) throws Exception {
        ClassReader classReader = new ClassReader(origin);
        ClassWriter classWriter = new ClassWriter(classReader, ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected ClassLoader getClassLoader() {
                return getTargetClassLoader();
            }
        };
        AtomicBoolean effect = new AtomicBoolean();
        classReader.accept(new ClassVisitor(ASM9, classWriter) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!shouldTraceMethod(currentClassName, access, name)) {
                    return mv;
                }
                boolean outerMethod = currentClassName.equals(className) && name.equals(method);
                effect.set(true);
                return new WAdviceAdapter(ASM9, mv, access, name, descriptor) {
                    private int startTimeVarIndex;
                    private int traceTokenVarIndex;
                    private final Label startTry = new Label();
                    private final Label endTry = new Label();
                    // The call in progress, null between calls. A handler that finds it set knows which call threw,
                    // so call sites need no handler of their own. Not allocated until the method is entered.
                    private int pendingKeyIndex = -1;
                    private int pendingStartIndex;
                    private final Set<Label> handlers = new HashSet<>();

                    private int line;
                    @Override
                    public void visitLineNumber(int line, Label start) {
                        super.visitLineNumber(line, start);
                        this.line = line;
                    }

                    @Override
                    public void onMethodEnter(){
                        startTimeVarIndex = asmStoreStartTime(mv);
                        if (outerMethod) {
                            mv.visitLdcInsn(uuid.toString());
                            mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                    "traceEnter", "(Ljava/lang/String;)Ljava/lang/Object;", false);
                            traceTokenVarIndex = newLocal(Type.getType(Object.class));
                            mv.visitVarInsn(ASTORE, traceTokenVarIndex);
                        }
                        pendingKeyIndex = newLocal(Type.getType(String.class));
                        pendingStartIndex = newLocal(Type.LONG_TYPE);
                        clearPending();
                        mv.visitInsn(LCONST_0);
                        mv.visitVarInsn(LSTORE, pendingStartIndex);
                        mv.visitLabel(startTry);
                    }

                    @Override
                    public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
                        super.visitTryCatchBlock(start, end, handler, type);
                        handlers.add(handler);
                    }

                    @Override
                    public void visitLabel(Label label) {
                        super.visitLabel(label);
                        if (pendingKeyIndex >= 0 && handlers.contains(label)) {
                            recordPendingFailure();
                            clearPending();
                        }
                    }

                    private void clearPending() {
                        mv.visitInsn(ACONST_NULL);
                        // ASM derives handler frames from block entry states only, so the variable must have
                        // the same type everywhere. A plain null here fails verification.
                        mv.visitTypeInsn(CHECKCAST, "java/lang/String");
                        mv.visitVarInsn(ASTORE, pendingKeyIndex);
                    }

                    private void recordPendingFailure() {
                        mv.visitLdcInsn(uuid.toString());
                        mv.visitVarInsn(ALOAD, pendingKeyIndex);
                        mv.visitVarInsn(LLOAD, pendingStartIndex);
                        mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                "traceSubCallFailed", "(Ljava/lang/String;Ljava/lang/String;J)V", false);
                    }

                    @Override
                    protected void onMethodExit(int opcode) {
                        // A throw may still be caught inside the method; only the outer handler sees real exits.
                        if (opcode != ATHROW) {
                            emitExit(false);
                        }
                    }

                    @Override
                    public void visitMaxs(int maxStack, int maxLocals) {
                        // Without this, an exception from a callee would skip the exit and leave the context open.
                        mv.visitLabel(endTry);
                        recordPendingFailure();
                        emitExit(true);
                        mv.visitInsn(ATHROW);
                        mv.visitTryCatchBlock(startTry, endTry, endTry, "java/lang/Throwable");
                        super.visitMaxs(maxStack, maxLocals);
                    }

                    private void emitExit(boolean error) {
                        if (outerMethod) {
                            mv.visitVarInsn(ALOAD, traceTokenVarIndex);
                            mv.visitVarInsn(LLOAD, startTimeVarIndex);
                            mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                    "traceExit", "(Ljava/lang/Object;J)V", false);
                        } else if (error) {
                            mv.visitLdcInsn(uuid.toString());
                            mv.visitLdcInsn("line" + line + "," + currentClassName + "#" + name);
                            mv.visitVarInsn(LLOAD, startTimeVarIndex);
                            mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                    "traceSubCallFailed", "(Ljava/lang/String;Ljava/lang/String;J)V", false);
                        } else {
                            int localDurationIndex = asmCalculateCost(mv, startTimeVarIndex);
                            mv.visitLdcInsn(uuid.toString());
                            mv.visitLdcInsn("line" + line + "," + currentClassName + "#" + name);
                            mv.visitVarInsn(LLOAD, localDurationIndex);
                            mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                    "traceSubCall", "(Ljava/lang/String;Ljava/lang/String;J)V", false);
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcodeAndSource, String owner, String name, String descriptor, boolean isInterface) {
                        // by default ignore the <init>, append, toString methods
                        if (owner.equals("w/bridge/DiagnosticBridge")
                                || Global.ignoreTraceMethods.contains(name) ||
                            (owner.startsWith("java/lang") && !owner.startsWith("java/lang/Thread"))) {
                            super.visitMethodInsn(opcodeAndSource, owner, name, descriptor, isInterface);
                            return;
                        }

                        String key = "line" + line + "," + owner.replace("/", ".") + "#" + name;
                        // Arguments of a super(...) or this(...) call are evaluated before the method is entered.
                        boolean entered = pendingKeyIndex >= 0;
                        // long start = System.currentTimeMillis();
                        mv.visitMethodInsn(INVOKESTATIC, "java/lang/System", "currentTimeMillis", "()J", false);
                        int localStart = entered ? pendingStartIndex : newLocal(Type.LONG_TYPE);
                        mv.visitVarInsn(LSTORE, localStart);
                        if (entered) {
                            mv.visitLdcInsn(key);
                            mv.visitVarInsn(ASTORE, pendingKeyIndex);
                        }

                        // execute original method
                        super.visitMethodInsn(opcodeAndSource, owner, name, descriptor, isInterface);
                        if (entered) {
                            clearPending();
                        }
                        // long duration = System.currentTimeMillis() - start;
                        int localDurationIndex = asmCalculateCost(mv, localStart);
                        mv.visitLdcInsn(uuid.toString());
                        mv.visitLdcInsn(key);
                        mv.visitVarInsn(LLOAD, localDurationIndex);
                        mv.visitMethodInsn(INVOKESTATIC, "w/bridge/DiagnosticBridge",
                                "traceSubCall", "(Ljava/lang/String;Ljava/lang/String;J)V", false);
                    }
                };
            }
        }, ClassReader.EXPAND_FRAMES);
        if (!effect.get()) {
            throw new IllegalArgumentException("Method not declared here.");
        }
        byte[] result = classWriter.toByteArray();
        status = 1;
        return result;
    }

    private boolean shouldTraceMethod(String currentClassName, int access, String name) {
        Set<String> methods = targetMethods.get(currentClassName);
        if (methods == null) {
            return false;
        }
        if (methods.contains(name)) {
            return true;
        }
        return methods.contains("*") && !name.equals("<init>") && !name.equals("<clinit>") && (access & ACC_SYNTHETIC) == 0;
    }

    public static void enterTrace(String uuid) {
        Map<String, TraceCtx> contexts = traceCtx.get();
        TraceCtx existing = contexts.get(uuid);
        if (existing == null) {
            contexts.put(uuid, new TraceCtx());
        } else {
            existing.stackDeep++;
        }
    }

    public static void subTrace(String uuid, String key, long duration, boolean failed) {
        TraceCtx ctx = traceCtx.get().get(uuid);
        if (ctx == null) {
            return;
        }
        Map<String, int[]> map = ctx.traceContent;
        int[] arr = map.computeIfAbsent(key, k->new int[3]);
        arr[0] += (int) duration;
        arr[1] += 1;
        if (failed) {
            arr[2] += 1;
        }
    }


    public static boolean traceSummary(long start, long minCost, String uuid, String traceId,
                                       String outerSig, boolean ignoreZero) {
        TraceCtx ctx = traceCtx.get().get(uuid);
        if (ctx == null) {
            return true;
        }
        int deep = --ctx.stackDeep;
        StringBuilder sb = new StringBuilder();
        if (deep <= 0) {
            boolean requestContextFilled = false;
            try {
                long cost = System.currentTimeMillis() - start;
                if (cost >= minCost) {
                    w.Global.checkCountAndUnload(uuid);
                    w.util.RequestUtils.fillCurThread(traceId);
                    requestContextFilled = true;
                    sb.append(outerSig).append(", total cost:").append(cost).append("ms\n");
                    Map<String, int[]> map = ctx.traceContent;
                    map.forEach((k, v) -> {
                        if (v[0] != 0 || v[2] != 0 || !ignoreZero) {
                            sb.append(">>").append(k).append(" hit:").append(v[1]).append("times, total cost:").append(v[0]).append("ms")
                                    .append(v[2] == 0 ? "" : ", exception:" + v[2]).append("\n");
                        }
                    });
                    w.Global.info(sb);
                }
            } finally {
                try {
                    if (requestContextFilled) {
                        w.util.RequestUtils.clearRequestCtx();
                    }
                } finally {
                    Map<String, TraceCtx> ctxMap = traceCtx.get();
                    ctxMap.remove(uuid);
                    if (ctxMap.isEmpty()) {
                        traceCtx.remove();
                    }
                }
            }
            return true;
        }
        return false;
    }

    public static boolean hasTraceContext(String uuid) {
        return traceCtx.get().containsKey(uuid);
    }

    public static void recursiveRecord(String uuid) {
        // Retained for compatibility with already transformed methods. Entry owns depth accounting.
    }

    public boolean equals(Object other) {
        if (other instanceof TraceTransformer) {
            return this.uuid.equals(((TraceTransformer) other).getUuid());
        }
        return false;
    }

    @Override
    public String desc() {
        return "Trace_" + getClassName() + "#" + method;
    }

    @Override
    public void clear() {
        traceCtx.get().remove(this.uuid.toString());
        DiagnosticRuntime.unregister(uuid.toString());
    }

    public static class TraceCtx {
        int stackDeep = 1;
        // cost in ms, hits, hits that threw
        Map<String, int[]> traceContent = new LinkedHashMap<>();
    }
}

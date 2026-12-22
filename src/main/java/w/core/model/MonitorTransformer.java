package w.core.model;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
import w.Global;
import w.core.asm.WAdviceAdapter;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.diagnostic.MonitorStats;
import w.util.RequestUtils;
import w.web.message.MonitorMessage;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.objectweb.asm.Opcodes.ACC_ABSTRACT;
import static org.objectweb.asm.Opcodes.ACC_BRIDGE;
import static org.objectweb.asm.Opcodes.ACC_NATIVE;
import static org.objectweb.asm.Opcodes.ASM9;

/**
 * Counts calls and latency of a method for a fixed window, logs one summary, then uninstalls itself.
 */
public class MonitorTransformer extends BaseClassTransformer {
    public static final int MAX_DURATION_SECONDS = 3600;
    private static final String BRIDGE = "w/bridge/DiagnosticBridge";
    private static final ScheduledThreadPoolExecutor TIMER = createTimer();

    private final String method;
    private final int duration;
    private final MonitorStats stats;

    public MonitorTransformer(MonitorMessage message) {
        String signature = message.getSignature();
        int separator = signature == null ? -1 : signature.lastIndexOf('#');
        if (separator <= 0 || separator == signature.length() - 1) {
            throw new IllegalArgumentException("signature must be fully.qualified.ClassName#methodName");
        }
        if (message.getDuration() < 1 || message.getDuration() > MAX_DURATION_SECONDS) {
            throw new IllegalArgumentException("duration must be between 1 and " + MAX_DURATION_SECONDS + " seconds");
        }
        this.className = signature.substring(0, separator);
        this.method = signature.substring(separator + 1);
        this.traceId = message.getId();
        this.duration = message.getDuration();
        this.stats = new MonitorStats(uuid.toString(), signature, duration);
    }

    public String getMethod() {
        return method;
    }

    public MonitorStats stats() {
        return stats;
    }

    /**
     * Open the window. Called once the target class is retransformed, so installation time is not measured.
     */
    public void start() {
        stats.start(System.nanoTime());
        // Deleting the transformer calls clear(), which logs the summary. Manual delete and reset share that path.
        TIMER.schedule(() -> {
            RequestUtils.fillCurThread(traceId);
            try {
                Global.deleteTransformer(uuid);
            } finally {
                RequestUtils.clearRequestCtx();
            }
        }, duration, TimeUnit.SECONDS);
    }

    @Override
    public byte[] transform(byte[] origin) {
        ClassReader reader = new ClassReader(origin);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected ClassLoader getClassLoader() {
                return getTargetClassLoader();
            }
        };
        AtomicBoolean effect = new AtomicBoolean();
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
                // A compiler generated bridge only forwards to the real method and would count each call twice.
                if (!name.equals(method) || (access & (ACC_ABSTRACT | ACC_NATIVE | ACC_BRIDGE)) != 0) {
                    return delegate;
                }
                effect.set(true);
                return new MonitorAdvice(delegate, access, name, descriptor);
            }
        }, ClassReader.EXPAND_FRAMES);
        if (!effect.get()) {
            throw new IllegalArgumentException("No method body to monitor: " + className + "#" + method);
        }
        status = 1;
        return writer.toByteArray();
    }

    private final class MonitorAdvice extends WAdviceAdapter {
        private final Label startTry = new Label();
        private final Label endTry = new Label();
        private int startIndex;

        private MonitorAdvice(MethodVisitor visitor, int access, String name, String descriptor) {
            super(ASM9, visitor, access, name, descriptor);
        }

        @Override
        protected void onMethodEnter() {
            mv.visitLdcInsn(uuid.toString());
            mv.visitMethodInsn(INVOKESTATIC, BRIDGE, "monitorEnter", "(Ljava/lang/String;)J", false);
            startIndex = newLocal(Type.LONG_TYPE);
            mv.visitVarInsn(LSTORE, startIndex);
            mv.visitLabel(startTry);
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
            mv.visitLabel(endTry);
            // The exception stays on the stack while the callback runs.
            emitExit(true);
            mv.visitInsn(ATHROW);
            mv.visitTryCatchBlock(startTry, endTry, endTry, "java/lang/Throwable");
            super.visitMaxs(maxStack, maxLocals);
        }

        private void emitExit(boolean error) {
            mv.visitLdcInsn(uuid.toString());
            mv.visitVarInsn(LLOAD, startIndex);
            mv.visitInsn(error ? ICONST_1 : ICONST_0);
            mv.visitMethodInsn(INVOKESTATIC, BRIDGE, "monitorExit", "(Ljava/lang/String;JZ)V", false);
        }
    }

    @Override
    public String desc() {
        return "Monitor_" + getClassName() + "#" + method;
    }

    @Override
    public void clear() {
        String summary = stats.finish(System.nanoTime());
        DiagnosticRuntime.unregister(uuid.toString());
        if (summary == null) {
            return;
        }
        RequestUtils.fillCurThread(traceId);
        try {
            Global.info(summary);
        } finally {
            RequestUtils.clearRequestCtx();
        }
    }

    private static ScheduledThreadPoolExecutor createTimer() {
        ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "swapper-monitor");
            thread.setDaemon(true);
            return thread;
        });
        // No idle thread is left in the target JVM when nothing is being monitored.
        timer.setKeepAliveTime(10, TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
        return timer;
    }
}

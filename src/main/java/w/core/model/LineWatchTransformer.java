package w.core.model;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.AnalyzerAdapter;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;
import w.bridge.DiagnosticBridge;
import w.core.WatchScript;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.diagnostic.LineWatchConfig;
import w.web.message.LineWatchMessage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LineWatchTransformer extends BaseClassTransformer {
    private static final Type BRIDGE = Type.getType(DiagnosticBridge.class);
    private static final Type STRING = Type.getType(String.class);
    private static final Type OBJECT = Type.getType(Object.class);
    private static final Method RESERVE = new Method("reserveLine", "(Ljava/lang/String;)Ljava/lang/Object;");
    private static final Method HIT = new Method("lineHit", "(Ljava/lang/Object;[Ljava/lang/String;[Ljava/lang/Object;)V");
    private final String method;
    /** Null when the source line alone selects the overload. */
    private final String descriptor;
    private final int line;
    private final transient LineWatchMessage request;

    public LineWatchTransformer(LineWatchMessage request) {
        String signature = request.getSignature();
        int split = signature == null ? -1 : signature.indexOf('#');
        if (split <= 0 || split == signature.length() - 1) {
            throw new IllegalArgumentException("signature must be fully.qualified.Class#method");
        }
        className = signature.substring(0, split);
        method = signature.substring(split + 1);
        String requested = request.getDescriptor() == null ? "" : request.getDescriptor().trim();
        descriptor = requested.isEmpty() ? null : requested;
        line = request.getLine();
        if (descriptor != null && !descriptor.startsWith("(")) {
            throw new IllegalArgumentException("descriptor must be a JVM method descriptor such as (I)V");
        }
        if (line < 1 || line > 65535) {
            throw new IllegalArgumentException("line must be a source line 1..65535");
        }
        traceId = request.getId();
        limitHits(request.getMaxHit());
        this.request = request;
    }

    public LineWatchConfig config() throws Exception {
        String groovy = request.getGroovy();
        boolean scripted = groovy != null && !groovy.trim().isEmpty();
        return new LineWatchConfig(uuid, request, WatchScript.compile(groovy, scripted, getTargetClassLoader()));
    }

    @Override
    public String groovySource() {
        return request.getGroovy();
    }

    @Override
    public String desc() {
        return "LineWatch_" + className + "#" + method + (descriptor == null ? "" : descriptor) + ":" + line;
    }

    @Override
    public void clear() {
        DiagnosticRuntime.unregister(uuid.toString());
    }

    @Override
    public byte[] transform(byte[] origin) {
        ClassReader reader = new ClassReader(origin);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected ClassLoader getClassLoader() {
                return getTargetClassLoader();
            }
        };
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            private boolean found;
            private boolean hasLines;
            private boolean probed;

            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor out = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals(method) || descriptor != null && !desc.equals(descriptor)) {
                    return out;
                }
                found = true;
                return new MethodNode(Opcodes.ASM9, access, name, desc, signature, exceptions) {
                    @Override
                    public void visitEnd() {
                        for (AbstractInsnNode insn : instructions) {
                            hasLines |= insn instanceof LineNumberNode;
                        }
                        probed |= instrument(reader.getClassName(), this);
                        accept(out);
                    }
                };
            }

            @Override
            public void visitEnd() {
                if (!found) {
                    throw new IllegalArgumentException("Method or descriptor not found: " + desc());
                }
                if (!hasLines) {
                    throw new IllegalArgumentException("Missing LineNumberTable (compile with -g): " + desc());
                }
                if (!probed) {
                    throw new IllegalArgumentException("Source line not found in method: " + desc());
                }
                super.visitEnd();
            }
        }, ClassReader.EXPAND_FRAMES);
        status = 1;
        return writer.toByteArray();
    }

    private boolean instrument(String owner, MethodNode body) {
        AnalyzerAdapter frame = new AnalyzerAdapter(owner, body.access, method, body.desc, null);
        Map<AbstractInsnNode, InsnList> probes = new LinkedHashMap<>();
        boolean entry = true;
        boolean pending = false;
        for (AbstractInsnNode insn : body.instructions) {
            if (insn instanceof LineNumberNode) {
                pending = ((LineNumberNode) insn).line == line;
            } else if (pending && insn.getOpcode() >= 0) {
                // Apply the frame and all labels at this PC first, including branch/handler targets.
                pending = false;
                if (frame.locals == null || frame.locals.contains(Opcodes.UNINITIALIZED_THIS)) {
                    throw new IllegalArgumentException("Unavailable frame or uninitialized receiver at " + desc());
                }
                if (body.localVariables == null || body.localVariables.isEmpty()) {
                    throw new IllegalArgumentException("Missing LocalVariableTable (compile with -g): " + desc());
                }
                List<LocalVariableNode> live = liveVariables(body, insn, frame.locals);
                if (entry) {
                    includeEntryArguments(owner, body, live);
                }
                probes.put(insn, probe(live));
            }
            if (insn.getOpcode() >= 0) {
                entry = false;
            }
            insn.accept(frame);
        }
        probes.forEach(body.instructions::insertBefore);
        return !probes.isEmpty();
    }

    private List<LocalVariableNode> liveVariables(MethodNode body, AbstractInsnNode insn, List<Object> frame) {
        int position = body.instructions.indexOf(insn);
        List<LocalVariableNode> live = new ArrayList<>();
        for (LocalVariableNode var : body.localVariables) {
            if (body.instructions.indexOf(var.start) <= position && position < body.instructions.indexOf(var.end)
                    && var.index < frame.size() && compatible(Type.getType(var.desc), frame.get(var.index))) {
                live.add(var);
            }
        }
        return live;
    }

    // Advice may start its first line before the original LVT ranges. At method entry only,
    // the JVM guarantees the receiver and parameter slots, regardless of the LVT start PC.
    private void includeEntryArguments(String owner, MethodNode body, List<LocalVariableNode> live) {
        int slot = 0;
        if ((body.access & Opcodes.ACC_STATIC) == 0) {
            addArgument(body, live, slot++, "L" + owner + ";", "this");
        }
        int index = 0;
        for (Type type : Type.getArgumentTypes(body.desc)) {
            addArgument(body, live, slot, type.getDescriptor(), "arg" + index++);
            slot += type.getSize();
        }
    }

    private void addArgument(MethodNode body, List<LocalVariableNode> live, int slot, String desc, String fallback) {
        if (live.stream().anyMatch(var -> var.index == slot)) {
            return;
        }
        String name = body.localVariables.stream().filter(var -> var.index == slot && desc.equals(var.desc))
                .min(java.util.Comparator.comparingInt(var -> body.instructions.indexOf(var.start)))
                .map(var -> var.name).orElse(fallback);
        live.add(new LocalVariableNode(name, desc, null, null, null, slot));
    }

    // TOP, uninitialized-this and NEW labels cannot be passed to the bridge as objects.
    private boolean compatible(Type type, Object slot) {
        switch (type.getSort()) {
            case Type.OBJECT:
            case Type.ARRAY:
                return slot instanceof String || Opcodes.NULL.equals(slot);
            case Type.LONG:
                return Opcodes.LONG.equals(slot);
            case Type.FLOAT:
                return Opcodes.FLOAT.equals(slot);
            case Type.DOUBLE:
                return Opcodes.DOUBLE.equals(slot);
            default:
                return Opcodes.INTEGER.equals(slot);
        }
    }

    private InsnList probe(List<LocalVariableNode> live) {
        if (live.size() > 64) {
            throw new IllegalArgumentException("More than 64 live variables at " + desc());
        }
        MethodNode buffer = new MethodNode();
        GeneratorAdapter code = new GeneratorAdapter(buffer, Opcodes.ACC_STATIC, "probe", "()V");
        Label record = code.newLabel();
        Label done = code.newLabel();
        // Both branches consume only the operands they push, even in a chained expression.
        code.push(uuid.toString());
        code.invokeStatic(BRIDGE, RESERVE);
        code.dup();
        code.ifNonNull(record);
        code.pop();
        code.goTo(done);
        code.mark(record);
        code.push(live.size());
        code.newArray(STRING);
        for (int i = 0; i < live.size(); i++) {
            code.dup();
            code.push(i);
            code.push(live.get(i).name);
            code.arrayStore(STRING);
        }
        code.push(live.size());
        code.newArray(OBJECT);
        for (int i = 0; i < live.size(); i++) {
            LocalVariableNode var = live.get(i);
            Type type = Type.getType(var.desc);
            code.dup();
            code.push(i);
            // Original slot, bypass GeneratorAdapter's local remapping.
            buffer.visitVarInsn(type.getOpcode(Opcodes.ILOAD), var.index);
            code.valueOf(type);
            code.arrayStore(OBJECT);
        }
        code.invokeStatic(BRIDGE, HIT);
        code.mark(done);
        return buffer.instructions;
    }
}

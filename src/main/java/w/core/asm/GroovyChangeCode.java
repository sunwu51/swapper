package w.core.asm;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.objectweb.asm.Opcodes.*;

/** Emits only bootstrap-visible references. A removed patch falls through to the original bytecode. */
public final class GroovyChangeCode {
    private static final Type BRIDGE = Type.getObjectType("w/bridge/DiagnosticBridge");
    private static final Type HANDLE = Type.getType(java.lang.invoke.MethodHandle.class);
    private static final Method LOOKUP = new Method("replacement", "(Ljava/lang/String;)Ljava/lang/invoke/MethodHandle;");
    private static final Method INVOKE = new Method("invokeExact",
            "(Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/Class;Ljava/lang/invoke/MethodHandle;)Ljava/lang/Object;");

    private GroovyChangeCode() {}

    public static void replaceBody(MethodNode method, String id) {
        if (method.name.startsWith("<") || (method.access & (ACC_NATIVE | ACC_ABSTRACT)) != 0) {
            throw new IllegalArgumentException("Groovy requires a concrete, non-constructor method");
        }
        MethodNode code = new MethodNode();
        GeneratorAdapter g = new GeneratorAdapter(code, method.access, method.name, method.desc);
        Label original = lookup(g, id);
        if ((method.access & ACC_STATIC) == 0) {
            g.loadThis();
        } else {
            g.visitInsn(ACONST_NULL);
        }
        g.loadArgArray();
        invoke(g, Type.getReturnType(method.desc), null);
        g.returnValue();
        g.mark(original);
        g.pop();
        method.instructions.insert(code.instructions);
    }

    public static void replaceCall(MethodNode outer, MethodInsnNode call, String id) {
        if (call.name.startsWith("<")) {
            throw new IllegalArgumentException("Cannot replace constructor calls");
        }
        MethodNode code = new MethodNode();
        GeneratorAdapter g = new GeneratorAdapter(code, outer.access, outer.name, outer.desc);
        Label original = lookup(g, id);
        // The stack contains the original receiver (if any), arguments and lookup result.
        // Use fresh slots without remapping the surrounding method's existing locals.
        int handleSlot = outer.maxLocals++;
        code.visitVarInsn(ASTORE, handleSlot);
        Type[] args = Type.getArgumentTypes(call.desc);
        int[] slots = new int[args.length];
        for (int i = args.length - 1; i >= 0; i--) {
            slots[i] = outer.maxLocals;
            outer.maxLocals += args[i].getSize();
            code.visitVarInsn(args[i].getOpcode(ISTORE), slots[i]);
        }
        code.visitVarInsn(ALOAD, handleSlot);
        if (call.getOpcode() == INVOKESTATIC) {
            g.visitInsn(ACONST_NULL);
        } else {
            g.swap();
        }
        g.push(args.length);
        Type object = Type.getType(Object.class);
        g.newArray(object);
        for (int i = 0; i < args.length; i++) {
            g.dup();
            g.push(i);
            code.visitVarInsn(args[i].getOpcode(ILOAD), slots[i]);
            g.valueOf(args[i]);
            g.arrayStore(object);
        }
        int kind;
        switch (call.getOpcode()) {
            case INVOKEVIRTUAL: kind = H_INVOKEVIRTUAL; break;
            case INVOKEINTERFACE: kind = H_INVOKEINTERFACE; break;
            case INVOKESPECIAL: kind = H_INVOKESPECIAL; break;
            case INVOKESTATIC: kind = H_INVOKESTATIC; break;
            default: throw new IllegalArgumentException("Unsupported invocation " + call.name);
        }
        invoke(g, Type.getReturnType(call.desc), new Handle(kind, call.owner, call.name, call.desc, call.itf));
        Label done = g.newLabel();
        g.goTo(done);
        g.mark(original);
        g.pop();
        outer.instructions.insertBefore(call, code.instructions);
        MethodNode tail = new MethodNode();
        tail.visitLabel(done);
        outer.instructions.insert(call, tail.instructions);
    }

    private static Label lookup(GeneratorAdapter g, String id) {
        g.push(id);
        g.invokeStatic(BRIDGE, LOOKUP);
        g.dup();
        Label original = g.newLabel();
        g.ifNull(original);
        return original;
    }

    private static void invoke(GeneratorAdapter g, Type result, Handle original) {
        if (result.equals(Type.VOID_TYPE)) {
            g.getStatic(Type.getType(Void.class), "TYPE", Type.getType(Class.class));
        } else {
            g.push(result);
        }
        if (original == null) {
            g.visitInsn(ACONST_NULL);
        } else {
            g.visitLdcInsn(original);
        }
        g.invokeVirtual(HANDLE, INVOKE);
        if (result.equals(Type.VOID_TYPE)) {
            g.pop();
        } else {
            g.unbox(result);
        }
    }
}

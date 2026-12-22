package w.core.asm;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.AnalyzerAdapter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Values already on the operand stack below a call's receiver and arguments, as in {@code a + call()}.
 * Entering an exception handler clears the stack, so code with handlers can only be inlined at such a
 * call if these values are kept in local variables meanwhile.
 */
public final class PendingStack {
    private static final PendingStack EMPTY = new PendingStack(Collections.emptyList());

    /** Load opcodes of the values, bottom of the stack first. */
    private final List<Integer> loads;

    private PendingStack(List<Integer> loads) {
        this.loads = loads;
    }

    /**
     * Finds the pending values of every matching call. A call is left out when its stack is unknown:
     * class files older than Java 6 have no stack frames to resume from after a jump.
     */
    public static Map<AbstractInsnNode, PendingStack> analyze(ClassNode owner, MethodNode method,
                                                              Predicate<MethodInsnNode> matcher) {
        Map<AbstractInsnNode, PendingStack> result = new HashMap<>();
        if ((owner.version & 0xffff) < Opcodes.V1_6) {
            return result;
        }
        AnalyzerAdapter adapter = new AnalyzerAdapter(Opcodes.ASM9, owner.name, method.access,
                method.name, method.desc, null) { };
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode && adapter.stack != null
                    && matcher.test((MethodInsnNode) instruction)) {
                result.put(instruction, below((MethodInsnNode) instruction, adapter.stack));
            }
            instruction.accept(adapter);
        }
        return result;
    }

    public static PendingStack empty() {
        return EMPTY;
    }

    private static PendingStack below(MethodInsnNode call, List<Object> stack) {
        // Both sizes count long and double as two slots.
        int consumed = Type.getArgumentsAndReturnSizes(call.desc) >> 2;
        if (call.getOpcode() == Opcodes.INVOKESTATIC) {
            consumed--;
        }
        List<Integer> loads = new ArrayList<>();
        for (Object value : stack.subList(0, stack.size() - consumed)) {
            if (value == Opcodes.TOP) {
                continue; // second slot of a long or double
            }
            if (value == Opcodes.INTEGER) {
                loads.add(Opcodes.ILOAD);
            } else if (value == Opcodes.LONG) {
                loads.add(Opcodes.LLOAD);
            } else if (value == Opcodes.FLOAT) {
                loads.add(Opcodes.FLOAD);
            } else if (value == Opcodes.DOUBLE) {
                loads.add(Opcodes.DLOAD);
            } else {
                loads.add(Opcodes.ALOAD);
            }
        }
        return new PendingStack(loads);
    }

    /** Number of local variable slots needed. */
    public int size() {
        return loads.stream().mapToInt(PendingStack::slots).sum();
    }

    /** Pops the values into the local variables starting at {@code firstVar}. */
    public void save(InsnList code, int firstVar) {
        int var = firstVar + size();
        for (int i = loads.size() - 1; i >= 0; i--) {
            var -= slots(loads.get(i));
            code.add(new VarInsnNode(loads.get(i) - Opcodes.ILOAD + Opcodes.ISTORE, var));
        }
    }

    /** Pushes the values back in their original order. */
    public void restore(InsnList code, int firstVar) {
        int var = firstVar;
        for (int load : loads) {
            code.add(new VarInsnNode(load, var));
            var += slots(load);
        }
    }

    private static int slots(int load) {
        return load == Opcodes.LLOAD || load == Opcodes.DLOAD ? 2 : 1;
    }
}

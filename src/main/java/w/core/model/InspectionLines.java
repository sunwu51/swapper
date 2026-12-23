package w.core.model;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Private decompiler input. Never install these bytes in the target VM. */
final class InspectionLines {
    final Map<String, byte[]> classes;
    private final List<Location> locations = new ArrayList<>();
    private final Map<Integer, Integer> decompiled = new HashMap<>();

    private InspectionLines(Map<String, byte[]> classes) {
        this.classes = classes;
    }

    static InspectionLines prepare(Map<String, byte[]> originals) {
        InspectionLines copy = new InspectionLines(new LinkedHashMap<>());
        for (Map.Entry<String, byte[]> entry : originals.entrySet()) {
            ClassReader reader = new ClassReader(entry.getValue());
            ClassNode node = new ClassNode();
            // No execution or verification of these copies. Dropping frames also avoids
            // overlapping stack maps when a redundant jump is removed.
            reader.accept(node, ClassReader.SKIP_FRAMES);
            for (MethodNode method : node.methods) {
                int line = -1;
                for (AbstractInsnNode insn : method.instructions.toArray()) {
                    if (insn instanceof LineNumberNode) {
                        line = ((LineNumberNode) insn).line;
                        method.instructions.remove(insn);
                    } else if (isRedundantJump(insn)) {
                        // Advice can emit a jump to the very next instruction.
                        method.instructions.remove(insn);
                    } else if (insn.getOpcode() >= 0) {
                        if (copy.locations.size() == 65535) {
                            // Never mix synthetic and real line numbers, even across class files.
                            return new InspectionLines(originals);
                        }
                        copy.locations.add(new Location(entry.getKey(), method.name, method.desc, line));
                        LabelNode start = new LabelNode();
                        method.instructions.insertBefore(insn, start);
                        method.instructions.insertBefore(insn, new LineNumberNode(copy.locations.size(), start));
                    }
                }
            }
            ClassWriter writer = new ClassWriter(reader, 0);
            node.accept(writer);
            copy.classes.put(entry.getKey(), writer.toByteArray());
        }
        return copy;
    }

    private static boolean isRedundantJump(AbstractInsnNode insn) {
        if (insn.getOpcode() == Opcodes.GOTO) {
            for (AbstractInsnNode next = insn.getNext(); next != null && next.getOpcode() < 0; next = next.getNext()) {
                if (next == ((JumpInsnNode) insn).label) {
                    return true;
                }
            }
        }
        return false;
    }

    int original(int id) {
        return locations.isEmpty() ? id : id > 0 && id <= locations.size() ? locations.get(id - 1).line : -1;
    }

    Integer mapped(int id) {
        return decompiled.get(id);
    }

    void resolve(int[] mapping, DecompileResult output) {
        Map<DecompileResult.SourceLine, Set<Integer>> groups = new LinkedHashMap<>();
        if (locations.isEmpty()) {
            output.setMappingWarning("Instruction mapping unavailable (empty class or >65535 instructions). "
                    + "Using legacy line mapping. Enter a source line manually.");
        }
        Map<Integer, Integer> legacy = new LinkedHashMap<>();
        for (int i = 0; mapping != null && i + 1 < mapping.length; i += 2) {
            int id = mapping[i];
            int target = mapping[i + 1];
            decompiled.putIfAbsent(id, target);
            if (original(id) >= 0) {
                legacy.putIfAbsent(original(id), target);
                if (!locations.isEmpty() && original(id) > 0 && target > 0) {
                    Location site = locations.get(id - 1);
                    DecompileResult.SourceLine key = new DecompileResult.SourceLine(
                            site.owner, site.method, site.descriptor, site.line);
                    groups.computeIfAbsent(key, ignored -> new TreeSet<>()).add(target);
                }
            }
        }
        int[] result = new int[legacy.size() * 2];
        int offset = 0;
        for (Map.Entry<Integer, Integer> entry : legacy.entrySet()) {
            result[offset++] = entry.getKey();
            result[offset++] = entry.getValue();
        }
        output.setLineMapping(result);
        groups.forEach((site, targets) -> {
            site.getDecompiledLines().addAll(targets);
            output.getSourceLines().add(site);
        });
    }

    private static final class Location {
        final String owner;
        final String method;
        final String descriptor;
        final int line;

        Location(String owner, String method, String descriptor, int line) {
            this.owner = owner;
            this.method = method;
            this.descriptor = descriptor;
            this.line = line;
        }
    }
}

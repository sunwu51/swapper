package w.core.model;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import w.Global;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static org.objectweb.asm.Opcodes.ACONST_NULL;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.DCONST_0;
import static org.objectweb.asm.Opcodes.DLOAD;
import static org.objectweb.asm.Opcodes.DSTORE;
import static org.objectweb.asm.Opcodes.FCONST_0;
import static org.objectweb.asm.Opcodes.FLOAD;
import static org.objectweb.asm.Opcodes.FSTORE;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.LCONST_0;
import static org.objectweb.asm.Opcodes.LLOAD;
import static org.objectweb.asm.Opcodes.LSTORE;
import static org.objectweb.asm.Opcodes.NOP;

/**
 * @author Frank
 * @date 2023/12/21 23:45
 */
@Getter
@Setter
public abstract class BaseClassTransformer implements ClassFileTransformer {
    protected UUID uuid = UUID.randomUUID();

    protected String className;

    protected String traceId;

    protected int status;

    /** Hits before automatic uninstall, 0 for the JVM default. */
    private int maxHit;

    private ClassLoader targetClassLoader;

    private boolean targetClassLoaderSet;

    private final Map<String, TransformApplyResult> applyResults = new ConcurrentHashMap<>();

    @Getter(AccessLevel.NONE)
    private final Set<Class<?>> appliedClasses =
            Collections.newSetFromMap(new ConcurrentHashMap<Class<?>, Boolean>());

    protected void limitHits(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("maxHit must not be negative");
        }
        this.maxHit = value;
    }

    public abstract byte[] transform(byte[] origin) throws Exception;

    public abstract String desc();

    /** Groovy source this transformer runs on hits, or null. */
    public String groovySource() {
        return null;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] origin) throws IllegalClassFormatException {
        if (className == null) {
            return origin;
        }
        className = className.replace("/", ".");
        if (Objects.equals(this.className, className) && matchesTargetLoader(loader)) {
            try{
                byte[] r = transform(origin);
                if (classBeingRedefined != null) {
                    appliedClasses.add(classBeingRedefined);
                }
                recordApplySuccess(loader, className);
                Global.info(className + " transformer " + uuid +  " added success <(^-^)>");
                return r;
            } catch (Throwable e) {
                recordApplyFailure(loader, className, e);
                Global.error(className + " transformer " + uuid + " added fail -(′д｀)-: ", e);
                // async to delete, because current thread holds the class lock
                CompletableFuture.runAsync(() -> Global.deleteTransformer(uuid));
            }
        }
        return null;
    }

    public void targetClassLoader(ClassLoader loader) {
        this.targetClassLoader = loader;
        this.targetClassLoaderSet = true;
    }

    public boolean matchesTargetClass(Class<?> type) {
        return type != null
                && Objects.equals(className, type.getName())
                && matchesTargetLoader(type.getClassLoader());
    }

    protected boolean matchesTargetLoader(ClassLoader loader) {
        return !targetClassLoaderSet || loader == targetClassLoader;
    }

    public boolean matchesTargetClassLoader(Class<?> type) {
        return type != null && matchesTargetLoader(type.getClassLoader());
    }

    public void beginApply(Class<?> clazz) {
        appliedClasses.add(clazz);
        applyResults.put(applyKey(clazz), TransformApplyResult.pending(clazz, uuid));
    }

    public Set<Class<?>> appliedClassesSnapshot() {
        return new HashSet<>(appliedClasses);
    }

    public boolean requiresRetransformOnDelete() {
        return true;
    }

    public TransformApplyResult getApplyResult(Class<?> clazz) {
        return applyResults.get(applyKey(clazz));
    }

    protected void recordApplySuccess(ClassLoader loader, String className) {
        applyResults.put(applyKey(loader, className), TransformApplyResult.success(loader, className, uuid));
    }

    protected void recordApplyFailure(ClassLoader loader, String className, Throwable e) {
        applyResults.put(applyKey(loader, className), TransformApplyResult.failure(loader, className, uuid, e));
    }

    private String applyKey(Class<?> clazz) {
        return applyKey(clazz.getClassLoader(), clazz.getName());
    }

    private String applyKey(ClassLoader loader, String className) {
        return className + "@" + System.identityHashCode(loader);
    }

    public void clear() {

    }

    public List<String> getExtraClassNames() {
        // Additional class names that this transformer may have instrumented.
        return new ArrayList<>();
    }

    protected String paramTypesToDescriptor(List<String> paramTypes) {
        StringBuilder s = new StringBuilder();
        for (String paramType : paramTypes) {
            s.append(paramTypeToDescriptor(paramType));
        }
        return "(" + s + ")";
    }

    protected String paramTypeToDescriptor(String paramType) {
        if (paramType == null || paramType.isEmpty() || paramType.contains("<")) {
            throw new IllegalArgumentException("error type");
        }
        switch (paramType) {
            case "int":
                return "I";
            case "long":
                return "J";
            case "float":
                return "F";
            case "boolean":
                return "Z";
            case "double":
                return "D";
            case "byte":
                return "B";
            case "short":
                return "S";
            case "char":
                return "C";
            default:
                if (paramType.endsWith("[]")) {
                    return "[" + paramTypeToDescriptor(paramType.substring(0, paramType.length() - 2));
                }
                return "L" + paramType.replace(".", "/") + ";";
        }
    }

    protected AbstractInsnNode loadVar(Type type, int index) {
        switch (type.getSort()) {
            case Type.INT:
            case Type.SHORT:
            case Type.BYTE:
            case Type.BOOLEAN:
            case Type.CHAR:
                return new VarInsnNode(ILOAD, index);
            case Type.FLOAT:
                return new VarInsnNode(FLOAD, index);
            case Type.DOUBLE:
                return new VarInsnNode(DLOAD, index);
            case Type.LONG:
                return new VarInsnNode(LLOAD, index);
            case Type.ARRAY:
            case Type.OBJECT:
                return new VarInsnNode(ALOAD, index);
            case Type.VOID:
                return new InsnNode(NOP);
            default:
                throw new RuntimeException("Unsupport type");
        }
    }

    protected List<AbstractInsnNode> storeVarWithDefaultValue(Type type, int index) {
        List<AbstractInsnNode> result = new ArrayList<>();
        switch (type.getSort()) {
            case Type.INT:
            case Type.SHORT:
            case Type.BYTE:
            case Type.BOOLEAN:
            case Type.CHAR:
                result.add(new InsnNode(ICONST_0));
                result.add(new VarInsnNode(ISTORE, index));
                return result;
            case Type.FLOAT:
                result.add(new InsnNode(FCONST_0));
                result.add(new VarInsnNode(FSTORE, index));
                return result;
            case Type.DOUBLE:
                result.add(new InsnNode(DCONST_0));
                result.add(new VarInsnNode(DSTORE, index));
                return result;
            case Type.LONG:
                result.add(new InsnNode(LCONST_0));
                result.add(new VarInsnNode(LSTORE, index));
                return result;
            case Type.ARRAY:
            case Type.OBJECT:
                result.add(new InsnNode(ACONST_NULL));
                result.add(new VarInsnNode(ASTORE, index));
                return result;
            case Type.VOID:
                return result;
            default:
                throw new RuntimeException("Unsupport type");
        }
    }
}

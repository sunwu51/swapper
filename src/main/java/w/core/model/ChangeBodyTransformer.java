package w.core.model;

import com.alibaba.fastjson2.annotation.JSONField;
import javassist.CtClass;
import javassist.CtMethod;
import javassist.Modifier;
import lombok.Data;

import org.codehaus.commons.compiler.CompileException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import w.Global;
import w.core.asm.GroovyChangeCode;
import w.core.compiler.WCompiler;
import w.core.constant.Codes;
import w.web.message.ChangeBodyMessage;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * @author Frank
 * @date 2023/12/21 13:46
 */
@Data
public class ChangeBodyTransformer extends ChangeTransformer {

    @JSONField(serialize = false, deserialize = false)
    transient ChangeBodyMessage message;

    String method;

    List<String> paramTypes;

    public ChangeBodyTransformer(ChangeBodyMessage message) {
        super(message.getMode(), message.getBody());
        this.className = message.getClassName();
        this.method = message.getMethod();
        this.message = message;
        this.traceId = message.getId();
        this.paramTypes = message.getParamTypes();
    }

    @Override
    public byte[] transform(byte[] origin) throws Exception {
        byte[] result = null;
        if (mode == Codes.CHANGE_BODY_MODE_USE_JAVASSIST) {
            // use javassist, message.body is the method body, a code block starts with { ends with }
            result = changeBodyByJavassist(origin);
        } else if (mode == Codes.CHANGE_BODY_MODE_USE_ASM || usesGroovy()) {
            // use asm, message.body is the whole method including signature, like `public void hi {}`
            result = changeBodyByASM(origin);
        }
        status = 1;
        return result;
    }

    private byte[] changeBodyByJavassist(byte[] origin) throws Exception {
        CtClass ctClass = Global.classPool.makeClass(new ByteArrayInputStream(origin));
        boolean effect = false;
        for (CtMethod declaredMethod : ctClass.getDeclaredMethods()) {
            if (Objects.equals(declaredMethod.getName(), method) &&
                    Arrays.equals(paramTypes.toArray(new String[0]),
                            Arrays.stream(declaredMethod.getParameterTypes()).map(CtClass::getName).toArray())
            ) {
                if ((declaredMethod.getModifiers() & Modifier.ABSTRACT) != 0) {
                    throw new IllegalArgumentException("Cannot change abstract method.");
                }
                if ((declaredMethod.getModifiers() & Modifier.NATIVE) != 0) {
                    throw new IllegalArgumentException("Cannot change native method.");
                }
                declaredMethod.setBody(message.getBody());
                effect = true;
            }
        }
        if (!effect) {
            throw new IllegalArgumentException("Method not declared here.");
        }
        byte[] result = ctClass.toBytecode();
        ctClass.detach();
        return result;
    }

    private byte[] changeBodyByASM(byte[] origin) throws Exception {

        boolean effect = false;
        String paramDes = paramTypesToDescriptor(paramTypes);

        ClassReader cr = new ClassReader(origin);
        ClassReader rcr = null;

        ClassNode targetClassNode = new ClassNode();
        cr.accept(targetClassNode, ClassReader.EXPAND_FRAMES);

        for (MethodNode mn : targetClassNode.methods) {
            // find target method
            if (mn.name.equals(method) && mn.desc.startsWith(paramDes)) {
                if (usesGroovy()) {
                    GroovyChangeCode.replaceBody(mn, uuid.toString());
                    effect = true;
                    continue;
                }
                // compile replacement
                rcr = compileReplacement(mn);
                ClassNode replacementClassNode = new ClassNode();
                rcr.accept(replacementClassNode, 0);
                for (MethodNode rmn : replacementClassNode.methods) {
                    if (rmn.name.equals(method) && rmn.desc.startsWith(paramDes)) {
                        mn.instructions = rmn.instructions;
                        mn.tryCatchBlocks = rmn.tryCatchBlocks;
                        mn.localVariables = rmn.localVariables;
                        effect = true;
                        break;
                    }
                }
            }
        }
        if (!effect) {
            throw new IllegalArgumentException("Method not declared here.");
        }
        ClassWriter classWriter = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected ClassLoader getClassLoader() {
                return getTargetClassLoader();
            }
        };

        targetClassNode.accept(classWriter);
        byte[] result = classWriter.toByteArray();
        return result;
    }

    public boolean equals(Object other) {
        if (other instanceof ChangeBodyTransformer) {
            return this.uuid.equals(((ChangeBodyTransformer) other).getUuid());
        }
        return false;
    }

    @Override
    public String desc() {
        return "ChangeBody_" + getClassName() + "#" + method + " " + paramTypes;
    }

    private ClassReader compileReplacement(MethodNode mn) {
        try {
            String descriptor = mn.desc;
            List<String> exceptions = mn.exceptions;
            StringBuilder m = new StringBuilder();
            // The compiled instructions are copied as is, so the argument slots must match the target.
            if ((mn.access & Opcodes.ACC_STATIC) != 0) {
                m.append("static ");
            }
            m.append(Type.getReturnType(descriptor).getClassName()).append(" ").append(method).append("(");
            Type[] params = Type.getArgumentTypes(descriptor);
            for (int i = 0; i < params.length; i++) {
                if (i != 0) {
                    m.append(", ");
                }
                m.append(params[i].getClassName()).append(" ").append("$").append(i + 1);
            }
            m.append(")");

            if (exceptions != null && !exceptions.isEmpty()) {
                m.append("throws ");
                for (int i = 0; i < exceptions.size(); i++) {
                    if (i != 0) {
                        m.append(",");
                    }
                    m.append(exceptions.get(i).replace("/", "."));
                }
            }

            m.append(message.getBody());

            return new ClassReader(WCompiler.compileMethod(className, m.toString()));
        }  catch (CompileException e) {
            throw new IllegalArgumentException("Source code compile error", e);
        }
    }
}

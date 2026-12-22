package w.core.model;

import lombok.Getter;
import w.bridge.DiagnosticBridge;
import w.core.GroovyReplacement;
import w.core.constant.Codes;

public abstract class ChangeTransformer extends BaseClassTransformer {
    @Getter
    protected final int mode;
    private final transient String body;

    protected ChangeTransformer(int mode, String body) {
        if (mode < 0 || mode > Codes.CHANGE_MODE_GROOVY) {
            throw new IllegalArgumentException("Expected mode 0 (Javassist), 1 (ASM) or 2 (Groovy)");
        }
        this.mode = mode;
        this.body = body;
    }

    public boolean usesGroovy() {
        return mode == Codes.CHANGE_MODE_GROOVY;
    }

    @Override
    public String groovySource() {
        return usesGroovy() ? body : null;
    }

    /** Lets the decompiler find the compiled script by transformer UUID. */
    public String scriptClassName() {
        return "SwapperReplacement_" + uuid.toString().replace("-", "");
    }

    public void registerScript() throws Exception {
        DiagnosticBridge.registerReplacement(uuid.toString(),
                GroovyReplacement.compile(body, getTargetClassLoader(), scriptClassName()));
    }

    @Override
    public void clear() {
        if (usesGroovy()) {
            DiagnosticBridge.removeReplacement(uuid.toString());
        }
    }
}

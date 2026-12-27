package w.core.model;

import lombok.Getter;
import w.bridge.DiagnosticBridge;
import w.core.GroovyReplacement;
import w.core.Engine;

public abstract class ChangeTransformer extends BaseClassTransformer {
    @Getter
    protected final Engine engine;
    private final transient String body;

    protected ChangeTransformer(Engine engine, String body) {
        this.engine = engine;
        this.body = body;
    }

    public boolean usesGroovy() {
        return engine == Engine.GROOVY;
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

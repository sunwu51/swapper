package w.web.message;

import lombok.Data;
import java.util.Map;
import w.core.Engine;

@Data
public abstract class WatchScriptMessage extends ClassTargetMessage implements RequestMessage {
    private String engine;
    private Map<String, String> libraries;
    private String script;
    /** Original Groovy-only payload. */
    private String groovy;

    public String scriptSource() {
        if (groovy == null || groovy.trim().isEmpty()) return script;
        if (Engine.script(engine) != Engine.GROOVY || (script != null && !script.trim().isEmpty())) {
            throw new IllegalArgumentException("Use script with engine, or groovy alone");
        }
        return groovy;
    }

    public String groovySource() {
        return Engine.script(engine) == Engine.GROOVY ? scriptSource() : null;
    }
}

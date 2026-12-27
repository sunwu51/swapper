package w.web.message;

import lombok.Data;
import w.core.Engine;

import java.util.List;

/**
 * request message to change the java method body
 *
 * @author Frank
 * @date 2023/11/25 22:08
 */
@Data
public class ChangeResultMessage extends ClassTargetMessage implements RequestMessage {
    String className;
    String method;
    List<String> paramTypes;
    String innerClassName;
    String innerMethod;
    String body;
    String engine;
    Integer mode;

    public Engine resolveEngine() {
        return Engine.replacement(engine, mode);
    }

    boolean includeNested = true;
    {
        type = MessageType.CHANGE_RESULT;
    }
}

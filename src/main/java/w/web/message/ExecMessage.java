package w.web.message;

import lombok.Data;
import java.util.Map;

/**
 * request message to execute some code in a new thread
 * @author Frank
 * @date 2023/11/25 22:08
 */
@Data
public class ExecMessage extends Message implements RequestMessage {
    {
        type = MessageType.EXEC;
    }

    String body;

    String engine;
    private Map<String, String> libraries;
    int mode; // Legacy reserved field, never selected the compiler.

    String classLoaderHash;
}

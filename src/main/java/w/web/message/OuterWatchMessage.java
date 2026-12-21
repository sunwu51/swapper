package w.web.message;

import lombok.Data;

import java.util.Map;

/**
 * Watch method message
 * @author Frank
 * @date 2023/11/26 19:49
 */
@Data
public class OuterWatchMessage extends ClassTargetMessage implements RequestMessage {
    {
        type = MessageType.OUTER_WATCH;
    }

    /**
     * The method signature with format: com.example.A#func
     */
    String signature;

    String innerSignature;

    int printFormat = 1;

    int depthForJson = 3;

    boolean includeNested = true;

    boolean printLvt;

    String ognl;

    String groovy;

    boolean scriptOnly;

    Map<String, String> variables;
}

package w.web.message;

import lombok.Data;

import java.util.Map;

/**
 * Watch method message
 * @author Frank
 * @date 2023/11/26 19:49
 */
@Data
public class WatchMessage extends ClassTargetMessage implements RequestMessage {
    {
        type = MessageType.WATCH;
    }

    /**
     * The method signature with format: com.example.A#func
     */
    String signature;

    int printFormat = 1;

    int depthForJson = 3;

    int minCost;

    String ognl;

    String groovy;

    boolean scriptOnly;

    Map<String, String> variables;
}

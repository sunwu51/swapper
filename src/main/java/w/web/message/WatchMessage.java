package w.web.message;

import lombok.Data;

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

    String groovy;

    boolean scriptOnly;

    /**
     * Uninstall after this many logged hits. 0 uses the JVM default, see Global.getMaxHit().
     */
    int maxHit;
}

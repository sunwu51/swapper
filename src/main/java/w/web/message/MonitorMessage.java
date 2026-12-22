package w.web.message;

import lombok.Data;

/**
 * Collect aggregate statistics of a method for a fixed time window, without logging each call.
 */
@Data
public class MonitorMessage extends ClassTargetMessage implements RequestMessage {
    {
        type = MessageType.MONITOR;
    }

    /**
     * The method signature with format: com.example.A#func
     */
    String signature;

    /**
     * Window length in seconds, counted from successful installation.
     */
    int duration = 60;
}

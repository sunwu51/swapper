package w.web.message;

import lombok.Data;

@Data
public class LineWatchMessage extends ClassTargetMessage implements RequestMessage {
    {
        type = MessageType.LINE_WATCH;
    }

    private String signature;
    private String descriptor;
    private int line;
    private int maxHit;
    private int printFormat = 1;
    private int depthForJson = 3;
}

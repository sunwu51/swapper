package w.web.message;

import lombok.Data;

@Data
public class LineWatchMessage extends WatchScriptMessage {
    {
        type = MessageType.LINE_WATCH;
    }

    private String signature;
    /** Optional. Only needed when overloads share one source line. */
    private String descriptor;
    private int line;
    private int maxHit;
    private int printFormat = 1;
    private int depthForJson = 3;
}

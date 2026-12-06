package tn.fss.ferforge.server.anchor;

/**
 * The anchor settings (design F11): the paying testnet account, its key, the topic and the topic's
 * submit key. Both keys are secrets: {@link #toString()} never shows them.
 */
public record AnchorSettings(String operatorId, String operatorKey, String topic, String submitKey, String event) {

    @Override
    public String toString() {
        return "anchors on the testnet topic " + topic + " paid by " + operatorId + ", event " + event;
    }
}

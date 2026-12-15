import Toybox.Lang;

module RemoteProtocol {
    const VERSION = 1;

    const TYPE_HELLO = "hello";
    const TYPE_CAPTURE = "capture";
    const TYPE_READY = "ready";
    const TYPE_CAPTURE_STARTED = "capture_started";
    const TYPE_CAPTURED = "captured";
    const TYPE_PREVIEW_URL = "preview_url";
    const TYPE_PREVIEW_MANIFEST = "preview_manifest";
    const TYPE_PREVIEW_ACK = "preview_ack";
    const TYPE_PREVIEW_NACK = "preview_nack";
    const TYPE_PREVIEW_FAILED = "preview_failed";
    const TYPE_ERROR = "error";

    function hello() as Lang.Dictionary {
        return {
            "v" => VERSION,
            "type" => TYPE_HELLO,
            "id" => 0
        };
    }

    function capture(
        id as Lang.Number,
        delaySeconds as Lang.Number
    ) as Lang.Dictionary {
        return {
            "v" => VERSION,
            "type" => TYPE_CAPTURE,
            "id" => id,
            "delay" => delaySeconds
        };
    }

    function previewAck(id as Lang.Number) as Lang.Dictionary {
        return {
            "v" => VERSION,
            "type" => TYPE_PREVIEW_ACK,
            "id" => id
        };
    }

    function previewNack(
        id as Lang.Number,
        partIndex as Lang.Number,
        reason as Lang.String
    ) as Lang.Dictionary {
        return {
            "v" => VERSION,
            "type" => TYPE_PREVIEW_NACK,
            "id" => id,
            "seq" => partIndex,
            "message" => reason
        };
    }
}

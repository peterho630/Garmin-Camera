import Toybox.Attention;
import Toybox.Application;
import Toybox.Communications;
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

class CameraRemoteView extends WatchUi.View {
    private const PREFIX = "https://gcamera-preview.peterho630.workers.dev/p/";
    private var _session = 0;
    private var _id = 0;
    private var _mode = "OFF";
    private var _detail = "Connecting";
    private var _delay = 0;
    private var _count = 0;
    private var _timer;
    private var _deadline;
    private var _visible = false;
    private var _width = 416;
    private var _divider = 232;
    private var _height = 416;
    private var _photo as Lang.Array<Lang.Dictionary> or Null;
    private var _incoming as Lang.Array<Lang.Dictionary> or Null;
    private var _part = 0;
    private var _attempt = 0;
    private var _listener = null;
    private var _display = false;
    private var _renderPending = false;
    private var _retry = 0;

    function initialize() {
        View.initialize();
        var last = Application.Storage.getValue("session");
        _incoming = null;
        _photo = null;
        _session = (last == null || last >= 2000000000) ? 1 : last + 1;
        Application.Storage.setValue("session", _session);
        _timer = new Timer.Timer();
        _deadline = new Timer.Timer();
    }

    function onShow() as Void {
        _visible = true;
        reconnect();
    }

    function onHide() as Void {
        _visible = false;
        resetWork();
        _display = false;
        _mode = "OFF";
    }

    private function resetWork() as Void {
        _deadline.stop();
        _timer.stop();
        _listener = null;
        if (_incoming != null && !_renderPending) {
            Communications.cancelAllRequests();
        }
        _incoming = null;
        _renderPending = false;
        _count = 0;
    }

    private function state(mode, detail) as Void {
        _mode = mode;
        _detail = detail;
        WatchUi.requestUpdate();
    }

    function reconnect() as Void {
        if (!_visible) { return; }
        resetWork();
        state("OFF", "Connecting");
        _deadline.start(method(:timeout), 6000, false);
        send(RemoteProtocol.hello());
    }

    function timeout() as Void {
        if (_mode.equals("WAIT") || _mode.equals("PART")) {
            fail("Preview timeout", _mode.equals("WAIT") ? null : "timeout");
        } else if (_mode.equals("OFF")) {
            state("OFF", "Tap to retry");
            if (_retry < 3) {
                _retry++;
                _deadline.start(method(:reconnect), _retry * 3000, false);
            }
        } else if (_mode.equals("SHOT")) {
            _timer.stop();
            _count = 0;
            state("OFF", "No reply");
            _deadline.start(method(:reconnect), 2000, false);
        }
    }

    function capture(delaySeconds) as Void {
        if (_display) { closePhoto(); return; }
        if (_mode.equals("SHOT")) { return; }
        if (_mode.equals("OFF")) {
            _retry = 0;
            reconnect();
            return;
        }
        resetWork();
        _id++;
        _delay = delaySeconds;
        vibrateTap();
        state("SHOT", "Sending");
        _deadline.start(method(:timeout), 12000, false);
        send(RemoteProtocol.capture(_id, _delay));
    }

    function handleTap(x, y) as Lang.Boolean {
        if (_display) { closePhoto(); return true; }
        if (y >= _divider) {
            capture(x < _width / 2 ? 3 : 0);
        } else if (_photo != null && _mode.equals("READY")) {
            _display = true;
            WatchUi.requestUpdate();
        } else if (_mode.equals("OFF")) {
            reconnect();
        }
        return true;
    }

    function closePhoto() as Lang.Boolean {
        if (!_display) { return false; }
        if (!_renderPending) {
            _display = false;
            WatchUi.requestUpdate();
        }
        return true;
    }

    function onPhoneMessage(data) as Void {
        if (!_visible || !(data instanceof Lang.Dictionary) ||
            data.get("v") != RemoteProtocol.VERSION || data.get("session") != _session) { return; }
        var type = data.get("type");
        if (type == null) { return; }
        if (type.equals(RemoteProtocol.TYPE_READY)) {
            if (_mode.equals("OFF")) {
                _deadline.stop();
                _retry = 0;
                state("READY", "");
            }
            return;
        }
        if (_id == 0 || data.get("id") != _id) { return; }
        if (type.equals(RemoteProtocol.TYPE_CAPTURE_STARTED) && _mode.equals("SHOT")) {
            if (_delay == 3 && _count == 0) {
                _count = 3;
                vibrateCountdown();
                _timer.start(method(:countdownTick), 1000, true);
            }
            state("SHOT", "Taking shot");
        } else if (type.equals(RemoteProtocol.TYPE_CAPTURED) && _mode.equals("SHOT")) {
            _timer.stop();
            _deadline.stop();
            _count = 0;
            vibrateSuccess();
            if (data.get("preview") == true) {
                state("WAIT", "Waiting");
                _deadline.start(method(:timeout), 100000, false);
            } else {
                state("READY", "Triggered");
            }
        } else if (type.equals(RemoteProtocol.TYPE_PREVIEW_MANIFEST) &&
            (_mode.equals("WAIT") || _mode.equals("SHOT"))) {
            beginPreview(data);
        } else if (type.equals(RemoteProtocol.TYPE_PREVIEW_FAILED) &&
            (_mode.equals("WAIT") || _mode.equals("PART") || _mode.equals("SHOT"))) {
            fail("No preview", null);
        } else if (type.equals(RemoteProtocol.TYPE_ERROR) && _mode.equals("SHOT")) {
            if ("reconnect".equals(data.get("message"))) {
                reconnect();
                return;
            }
            resetWork();
            state("READY", shortError(data.get("message")));
            vibrateError();
        }
    }

    function countdownTick() as Void {
        _count--;
        if (_count <= 0) { _timer.stop(); }
        else { vibrateCountdown(); }
        WatchUi.requestUpdate();
    }

    private function beginPreview(data) as Void {
        resetWork();
        _part = 0;
        _attempt = 0;
        if (data.get("parts") != 2 || data.get("cw") != 224 || data.get("ch") != 224) {
            fail("Bad preview", "bad_manifest");
            return;
        }
        var parts = [] as Lang.Array<Lang.Dictionary>;
        for (var i = 0; i < 2; i++) {
            var k = i.toString();
            var url = data.get("u" + k);
            if (!(url instanceof Lang.String) || url.find(PREFIX) != 0 ||
                data.get("x" + k) != 0 || data.get("y" + k) != i * 111 ||
                data.get("w" + k) != 224 || data.get("h" + k) != 113) {
                fail("Bad preview", "bad_manifest");
                return;
            }
            parts.add({"url" => url, "bitmap" => null});
        }
        _incoming = parts;
        _deadline.start(method(:timeout), 90000, false);
        requestPart();
    }

    function requestPart() as Void {
        if (_incoming == null) { return; }
        _attempt++;
        state("PART", (_attempt > 1 ? "Retry " : "Receiving ") + (_part+1).toString() + "/2");
        _listener = new PreviewImageListener(self, _id, _part);
        try {
            Communications.makeImageRequest(_incoming[_part].get("url") as Lang.String, {}, {
                :maxWidth => 224, :maxHeight => 113,
                :dithering => Communications.IMAGE_DITHERING_NONE
            }, _listener.method(:onResponse));
        } catch (error) {
            onImageResponse(_id, _part, -1, null);
        }
    }

    function onImageResponse(id, index, code, bitmap) as Void {
        if (_id != id || _incoming == null || index != _part || _listener == null) { return; }
        _listener = null;
        if (code == 200 && bitmap != null) {
            _incoming[index].put("bitmap", bitmap);
            if (_part == 0) {
                _part = 1;
                _attempt = 0;
                _timer.start(method(:requestPart), 250, false);
            } else {
                _display = true;
                _renderPending = true;
                WatchUi.requestUpdate();
            }
        } else if (_attempt < 4 && (code <= 0 || code == 200 || code == 408 ||
            code == 429 || code >= 500)) {
            _timer.start(method(:requestPart), _attempt == 1 ? 1000 : (_attempt == 2 ? 2500 : 5000), false);
        } else {
            var reason = code == 200 ? "decode" : "http_" + code.toString();
            fail("Part " + (_part + 1).toString() + " failed", reason);
        }
    }

    private function fail(detail, reason) as Void {
        resetWork();
        _display = false;
        state("READY", detail);
        vibrateError();
        if (reason != null) { send(RemoteProtocol.previewNack(_id, _part, reason)); }
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        _width = dc.getWidth();
        _height = dc.getHeight();
        _divider = _height * 56 / 100;
        dc.setColor(0x090F19, 0x090F19);
        dc.clear();
        if (_display) {
            try {
                drawPhoto(dc, _renderPending ? _incoming : _photo);
            } catch (error) {
                if (_renderPending) { fail("Display failed", "render_failed"); }
                else { _display = false; state("READY", "Display failed"); }
                return;
            }
            if (_renderPending) {
                _deadline.stop();
                _renderPending = false;
                _photo = _incoming;
                _incoming = null;
                _mode = "READY";
                _detail = "";
                vibratePreview();
                send(RemoteProtocol.previewAck(_id));
            }
            return;
        }
        var cx = _width / 2;
        var online = !_mode.equals("OFF");
        var blue = 0x6CB6FF;
        var white = 0xF6FAFF;
        var orange = 0xFFB15D;
        var hot = _mode.equals("SHOT");
        var busy = _mode.equals("PART") || _mode.equals("WAIT");
        var title = online ? "Connected" : "Disconnected";
        var tx = cx - dc.getTextWidthInPixels(title, Graphics.FONT_XTINY) / 2;
        color(dc, online ? 0x57E3AB : 0xFF6868);
        dc.fillCircle(tx - 6, 38, 5);
        label(dc, cx + 7, 38, Graphics.FONT_XTINY, title, online ? white : 0xFF7777);

        if (_count > 0) {
            ring(dc, cx, 139, 73, 0x23394F, 6, 360);
            ring(dc, cx, 139, 73, blue, 6, _count * 120);
            label(dc, cx, 139, Graphics.FONT_NUMBER_THAI_HOT, _count.toString(), white);
        } else if (busy || hot) {
            ring(dc, cx, 115, 42, 0x23394F, 5, 360);
            ring(dc, cx, 115, 42, hot ? orange : blue, 5,
                _mode.equals("PART") ? (_part == 0 ? 90 : 225) : 40);
            camera(dc, cx, 115, hot ? orange : blue);
            label(dc, cx, 190, Graphics.FONT_SMALL, _detail, white);
        } else {
            var f = Graphics.FONT_MEDIUM;
            var gw = dc.getTextWidthInPixels("G", f);
            var cw = dc.getTextWidthInPixels("Camera", f);
            label(dc, cx - cw / 2, 89, f, "G", blue);
            label(dc, cx + gw / 2, 89, f, "Camera", white);
            var hint = _detail;
            if (hint.equals("") && _photo != null) { hint = "Last photo"; }
            var iconY = hint.equals("") ? 170 : 149;
            var radius = hint.equals("") ? 44 : 30;
            color(dc, 0x152B45);
            dc.fillCircle(cx, iconY, radius + 7);
            color(dc, white);
            dc.fillCircle(cx, iconY, radius);
            camera(dc, cx, iconY, 0x277BD1);
            if (!hint.equals("")) {
                label(dc, cx, 207, Graphics.FONT_XTINY, hint, 0xB8D7F9);
            }
        }

        // The screen clips two full-width panels to its circular perimeter.
        var enabled = online && !hot;
        color(dc, enabled ? 0x153E6F : 0x1C293B);
        dc.fillRoundedRectangle(-20, _divider, cx + 17, _height - _divider + 16, 16);
        color(dc, enabled ? 0x88441C : 0x352A27);
        dc.fillRoundedRectangle(cx + 3, _divider, cx + 17, _height - _divider + 16, 16);
        dc.setPenWidth(3);
        color(dc, enabled ? blue : 0x465970);
        dc.drawLine(4, _divider, cx - 19, _divider);
        color(dc, enabled ? orange : 0x685342);
        dc.drawLine(cx + 19, _divider, _width - 4, _divider);
        dc.setPenWidth(1);
        var inset = _width * 22 / 100;
        label(dc, cx - inset, 302, Graphics.FONT_NUMBER_THAI_HOT, "3", enabled ? white : 0x8C9CB1);
        label(dc, cx + inset, 302, Graphics.FONT_NUMBER_THAI_HOT, "S", enabled ? white : 0xBAA594);
    }

    private function color(dc, ink) as Void {
        dc.setColor(ink, Graphics.COLOR_TRANSPARENT);
    }

    private function label(dc, x, y, font, text, ink) as Void {
        color(dc, ink);
        dc.drawText(x, y - Graphics.getFontHeight(font) / 2, font, text, Graphics.TEXT_JUSTIFY_CENTER);
    }

    private function ring(dc, x, y, r, ink, stroke, degrees) as Void {
        dc.setPenWidth(stroke);
        color(dc, ink);
        if (degrees == 360) { dc.drawCircle(x, y, r); }
        else { dc.drawArc(x, y, r, Graphics.ARC_CLOCKWISE, 90, (450 - degrees) % 360); }
        dc.setPenWidth(1);
    }

    private function camera(dc, x, y, ink) as Void {
        dc.setPenWidth(4);
        color(dc, ink);
        dc.drawRoundedRectangle(x - 20, y - 12, 40, 29, 6);
        dc.drawCircle(x, y + 2, 8);
        dc.drawLine(x - 12, y - 12, x - 7, y - 18);
        dc.drawLine(x - 7, y - 18, x + 5, y - 18);
        dc.drawArc(x + 10, y - 11, 9, Graphics.ARC_CLOCKWISE, 90, 0);
        dc.setPenWidth(1);
    }

    private function drawPhoto(dc, parts as Lang.Array<Lang.Dictionary>) as Void {
        var side = _width * 70 / 100;
        var scale = side.toFloat() / 224.0;
        var transform = new Graphics.AffineTransform();
        transform.setToScale(scale, scale);
        var opts = {:transform => transform, :filterMode => Graphics.FILTER_MODE_BILINEAR};
        for (var i = 0; i < 2; i++) {
            dc.drawBitmap2((_width - side) / 2, (_height - side) / 2 + (111 * i * scale).toNumber(),
                parts[i].get("bitmap"), opts);
        }
        label(dc, _width / 2, _height - 36, Graphics.FONT_XTINY, "Tap to close", 0xA2B6CB);
    }

    function onTransmitComplete() as Void {}

    function onTransmitError(id, type) as Void {
        if (!_visible || id != _id) { return; }
        if ((type.equals(RemoteProtocol.TYPE_CAPTURE) && _mode.equals("SHOT")) ||
            (type.equals(RemoteProtocol.TYPE_HELLO) && _mode.equals("OFF"))) {
            resetWork();
            state("OFF", "Send failed");
            if (_retry < 3) {
                _retry++;
                _deadline.start(method(:reconnect), _retry * 3000, false);
            }
        }
    }

    private function send(payload as Lang.Dictionary) as Void {
        payload.put("session", _session);
        var type = payload.get("type");
        try {
            Communications.transmit(payload, null, new CameraConnectionListener(self, _id, type));
        } catch (error) {
            onTransmitError(_id, type);
        }
    }

    private function shortError(message) {
        if (message == null) { return "Try again"; }
        var text = message.toString();
        if (text.equals("open_camera")) { return "Open camera"; }
        if (text.equals("capture_busy")) { return "Camera busy"; }
        if (text.equals("service_not_ready")) {
            return "Enable phone service";
        }
        if (text.equals("gesture_failed")) {
            return "Check calibration";
        }
        return "Phone not ready";
    }

    (:test)
    function exerciseScreens(dc, bitmap) {
        _mode = "READY";
        onUpdate(dc);
        _mode = "SHOT";
        _count = 3;
        onUpdate(dc);
        _count = 0;
        _mode = "PART";
        _detail = "Receiving 2/2";
        onUpdate(dc);
        _photo = [{"bitmap" => bitmap}, {"bitmap" => bitmap}];
        _mode = "READY";
        _display = true;
        onUpdate(dc);
        if (!_display || !closePhoto()) { return false; }
        onUpdate(dc);
        handleTap(208, 150);
        return _display && closePhoto();
    }

    private function vibrateTap() as Void {
        if (Attention has :vibrate) {
            Attention.vibrate([new Attention.VibeProfile(45, 80)]);
        }
    }

    private function vibrateCountdown() as Void {
        if (Attention has :vibrate) {
            Attention.vibrate([new Attention.VibeProfile(35, 65)]);
        }
    }

    private function vibrateSuccess() as Void {
        if (Attention has :vibrate) {
            Attention.vibrate([
                new Attention.VibeProfile(100, 300),
                new Attention.VibeProfile(0, 120),
                new Attention.VibeProfile(100, 300)
            ]);
        }
    }

    private function vibratePreview() as Void {
        if (Attention has :vibrate) {
            Attention.vibrate([new Attention.VibeProfile(65, 140)]);
        }
    }

    private function vibrateError() as Void {
        if (Attention has :vibrate) {
            Attention.vibrate([
                new Attention.VibeProfile(100, 100),
                new Attention.VibeProfile(0, 65),
                new Attention.VibeProfile(100, 100),
                new Attention.VibeProfile(0, 65),
                new Attention.VibeProfile(100, 100)
            ]);
        }
    }
}

class PreviewImageListener {
    private var _owner;
    private var _requestId;
    private var _partIndex;

    function initialize(owner, requestId, partIndex) {
        _owner = owner;
        _requestId = requestId;
        _partIndex = partIndex;
    }

    function onResponse(
        responseCode as Lang.Number,
        data as WatchUi.BitmapResource or Graphics.BitmapReference or Null
    ) as Void {
        _owner.onImageResponse(
            _requestId,
            _partIndex,
            responseCode,
            data
        );
    }
}

(:test)
function screenTest(logger) {
    var surface = Graphics.createBufferedBitmap({:width => 416, :height => 416});
    var tile = Graphics.createBufferedBitmap({:width => 224, :height => 113});
    var view = new CameraRemoteView();
    view.onUpdate(surface.get().getDc());
    return view.exerciseScreens(surface.get().getDc(), tile.get());
}

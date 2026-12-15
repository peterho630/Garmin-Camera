import Toybox.Application;
import Toybox.Communications;

class CameraRemoteApp extends Application.AppBase {
    private var _view;

    function initialize() {
        AppBase.initialize();
        _view = null;
    }

    function onStart(state) as Void {
        Communications.registerForPhoneAppMessages(method(:onPhoneMessage));
    }

    function onStop(state) as Void {
        Communications.registerForPhoneAppMessages(null);
    }

    function getInitialView() {
        _view = new CameraRemoteView();
        return [ _view, new CameraRemoteDelegate(_view) ];
    }

    function onPhoneMessage(message as Communications.PhoneAppMessage) as Void {
        if (_view != null) {
            _view.onPhoneMessage(message.data);
        }
    }
}

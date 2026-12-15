import Toybox.Communications;

class CameraConnectionListener extends Communications.ConnectionListener {
    private var _view;

    private var _id;
    private var _type;

    function initialize(view, id, type) {
        _id = id;
        _type = type;
        ConnectionListener.initialize();
        _view = view;
    }

    function onComplete() as Void {
        _view.onTransmitComplete();
    }

    function onError() as Void {
        _view.onTransmitError(_id, _type);
    }
}


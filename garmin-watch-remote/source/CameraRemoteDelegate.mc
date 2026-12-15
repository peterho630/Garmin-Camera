import Toybox.Lang;
import Toybox.WatchUi;

class CameraRemoteDelegate extends WatchUi.BehaviorDelegate {
    private var _view;

    function initialize(view) {
        BehaviorDelegate.initialize();
        _view = view;
    }

    function onBack() as Lang.Boolean {
        return _view.closePhoto();
    }

    function onSelect() as Lang.Boolean {
        _view.capture(0);
        return true;
    }

    function onTap(event as WatchUi.ClickEvent) as Lang.Boolean {
        var coordinates = event.getCoordinates();
        return _view.handleTap(coordinates[0], coordinates[1]);
    }

    function onNextPage() as Lang.Boolean {
        _view.capture(3);
        return true;
    }
}

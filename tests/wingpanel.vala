// Load the actual .so with the elementary OS 8 library, on a private test session bus.
[CCode (has_target = false)]
private delegate Wingpanel.Indicator? Factory (Module module, Wingpanel.IndicatorManager.ServerType server);

int main (string[] args) {
    Gtk.init (ref args);
    var module = Module.open (args[1], ModuleFlags.LAZY);
    assert (module != null);
    module.make_resident ();  // Wingpanel keeps plugins with registered GTypes loaded.
    void* symbol;
    assert (module.symbol ("get_indicator", out symbol));
    Factory create = (Factory) symbol;
    assert (create (module, Wingpanel.IndicatorManager.ServerType.GREETER) == null);
    var indicator = create (module, Wingpanel.IndicatorManager.ServerType.SESSION);
    assert (indicator != null && !indicator.visible);
    assert (indicator.get_display_widget () is Gtk.Image);
    var loop = new MainLoop ();
    bool opened = false;
    Timeout.add (60, () => {
        if (indicator.visible && !opened) {
            indicator.opened ();
            var box = (Gtk.Box) indicator.get_widget ();
            var children = box.get_children ();
            assert (((Gtk.Label) children.nth_data (0)).label == "Waiting for your phone");
            int count = 0;
            foreach (var item in children) {
                if (item is Gtk.ModelButton) {
                    count++;
                    if (item.name == "open") ((Gtk.Button) item).clicked ();
                }
            }
            assert (count == 5);
            opened = true;
            indicator.closed ();
        } else if (opened && !indicator.visible) {
            loop.quit ();
            return Source.REMOVE;
        }
        return Source.CONTINUE;
    });
    Timeout.add_seconds (12, () => { error ("Timed out waiting for receiver"); });
    loop.run ();
    return 0;
}

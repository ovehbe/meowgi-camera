// SPDX-License-Identifier: GPL-3.0-or-later
// This module runs in Wingpanel. All camera and transfer work stays in the receiver.
public class MeowgiIndicator : Wingpanel.Indicator {
    private Gtk.Image icon;
    private Gtk.Box menu;
    private Gtk.Label status;
    private DBusActionGroup? actions;
    private uint watch_id;
    private uint panel_id;

    public MeowgiIndicator () {
        Object (code_name: "dev.meowgi.Camera");
    }

    construct {
        icon = new Gtk.Image.from_icon_name ("dev.meowgi.Camera-symbolic", Gtk.IconSize.MENU);
        icon.tooltip_text = "Meowgi Camera";
        menu = new Gtk.Box (Gtk.Orientation.VERTICAL, 0);
        menu.margin_top = 5;
        menu.margin_bottom = 5;
        status = new Gtk.Label ("Meowgi Camera");
        status.ellipsize = Pango.EllipsizeMode.END;
        status.max_width_chars = 32;
        status.margin = 8;
        status.get_style_context ().add_class ("dim-label");
        menu.add (status);
        menu.add (new Gtk.Separator (Gtk.Orientation.HORIZONTAL));
        add_item ("Open Meowgi Camera", "open");
        add_item ("Copy latest", "copy");
        add_item ("Capture folder", "folder");
        menu.add (new Gtk.Separator (Gtk.Orientation.HORIZONTAL));
        add_item ("Preferences…", "preferences");
        add_item ("Quit receiver", "quit");
        menu.show_all ();
        icon.show ();

        // Do not activate a stopped receiver. A new login or restart gets a new proxy.
        watch_id = watch_receiver (this);
    }

    private static uint watch_receiver (MeowgiIndicator indicator) {
        var weak_self = WeakRef (indicator);
        return Bus.watch_name (
            BusType.SESSION, "dev.meowgi.Camera.Receiver", BusNameWatcherFlags.NONE,
            (connection, name, owner) => {
                var panel = weak_self.get () as MeowgiIndicator;
                if (panel != null) panel.attach (connection, owner);
            },
            () => {
                var panel = weak_self.get () as MeowgiIndicator;
                if (panel != null) panel.detach ();
            }
        );
    }

    private void add_item (string title, string command) {
        var button = new Gtk.ModelButton ();
        button.text = title;
        button.name = command;
        button.clicked.connect (activate);
        menu.add (button);
    }

    private void activate (Gtk.Button button) {
        close ();
        if (actions != null) actions.activate_action (button.name, null);
    }

    private void attach (DBusConnection connection, string owner) {
        detach ();
        actions = DBusActionGroup.get (connection, owner, "/dev/meowgi/Camera/Receiver");
        actions.action_added.connect (refresh);
        actions.action_state_changed.connect (refresh);
        actions.list_actions ();
        refresh ();
    }

    private void refresh () {
        if (actions == null || !actions.has_action ("open")) return;
        var message = actions.get_action_state ("status");
        if (message == null || !message.is_of_type (VariantType.STRING)) return;
        status.label = message.get_string ();
        icon.tooltip_text = "Meowgi Camera · " + status.label;
        visible = true;
        // Let the receiver suppress its generic AppIndicator only once ready.
        if (panel_id == 0) {
            panel_id = Bus.own_name (
                BusType.SESSION, "dev.meowgi.Camera.Wingpanel",
                BusNameOwnerFlags.DO_NOT_QUEUE
            );
        }
    }

    private void detach () {
        visible = false;
        actions = null;
        if (panel_id != 0) {
            Bus.unown_name (panel_id);
            panel_id = 0;
        }
    }

    public override Gtk.Widget get_display_widget () { return icon; }
    public override Gtk.Widget? get_widget () { return menu; }
    public override void opened () { refresh (); }
    public override void closed () {}

    ~MeowgiIndicator () {
        Bus.unwatch_name (watch_id);
        detach ();
    }
}

public Wingpanel.Indicator? get_indicator (Module module, Wingpanel.IndicatorManager.ServerType server_type) {
    if (server_type != Wingpanel.IndicatorManager.ServerType.SESSION) return null;
    return new MeowgiIndicator ();
}

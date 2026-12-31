package dev.meowgi.camera;

import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;

/** A local app list for dedicated phones. Never request or change the Home role. */
final class HomeApps {
  static boolean selected(Context context) {
    try {
      return isHome(context);
    } catch (SecurityException restricted) {
      return false;
    }
  }

  private static boolean isHome(Context context) {
    if (Build.VERSION.SDK_INT >= 29) {
      RoleManager roles = context.getSystemService(RoleManager.class);
      if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME))
        return roles.isRoleHeld(RoleManager.ROLE_HOME);
    }
    Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    ComponentName target = home.resolveActivity(context.getPackageManager());
    return target != null && context.getPackageName().equals(target.getPackageName());
  }

  private static final class App {
    final String label;
    final ComponentName component;

    App(ResolveInfo entry, PackageManager pm) {
      component = new ComponentName(entry.activityInfo.packageName, entry.activityInfo.name);
      CharSequence title = entry.loadLabel(pm);
      label = TextUtils.isEmpty(title) ? component.getPackageName() : title.toString();
    }
  }

  private static void launch(MainActivity ui, Intent intent) {
    try {
      ui.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    } catch (ActivityNotFoundException | SecurityException e) {
      Toast.makeText(ui, "App unavailable", Toast.LENGTH_SHORT).show();
    }
  }

  static AlertDialog open(MainActivity ui) {
    ArrayAdapter<App> apps = new ArrayAdapter<App>(ui, android.R.layout.simple_list_item_2) {
      @Override
      public View getView(int position, View view, ViewGroup parent) {
        if (view == null)
          view = ui.getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
        App app = getItem(position);
        TextView title = view.findViewById(android.R.id.text1);
        TextView subtitle = view.findViewById(android.R.id.text2);
        title.setSingleLine();
        subtitle.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        title.setText(app.label);
        subtitle.setText(app.component.getPackageName());
        return view;
      }
    };
    AlertDialog dialog = ui.show(new AlertDialog.Builder(ui)
        .setTitle("Apps")
        .setAdapter(apps, (d, n) -> launch(ui, Intent.makeMainActivity(apps.getItem(n).component)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)))
        .setNeutralButton("Android settings", (d, n) -> launch(ui, new Intent(Settings.ACTION_SETTINGS)))
        .setNegativeButton("Close", null));
    // Only enumerate the current profile on demand. Never persist or transfer app names.
    ui.link.disk.execute(() -> {
      PackageManager pm = ui.getPackageManager();
      Intent icons = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
      List<App> entries = new ArrayList<>();
      try {
        for (ResolveInfo entry : pm.queryIntentActivities(icons, 0)) {
          if (entry.activityInfo.exported && !ui.getPackageName().equals(entry.activityInfo.packageName))
            entries.add(new App(entry, pm));
        }
        Collator order = Collator.getInstance();
        entries.sort((a, b) -> order.compare(a.label, b.label));
      } catch (RuntimeException unavailable) {
        // Leave Android settings accessible if a package disappears or the query is restricted.
        ui.main.post(() -> {
          if (dialog.isShowing())
            Toast.makeText(ui, "Could not load all apps", Toast.LENGTH_SHORT).show();
        });
      }
      ui.main.post(() -> {
        if (dialog.isShowing() && !ui.isDestroyed()) apps.addAll(entries);
      });
    });
    return dialog;
  }
}

package dev.meowgi.camera;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import java.util.Arrays;

/** Transparent command shim. No key, accessibility or background camera interception. */
public final class ActionActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String name=getComponentName().getClassName();
        name=name.substring(name.lastIndexOf('.')+1);
        MainActivity current=MainActivity.current.get();
        if(state==null && Arrays.asList(Actions.IDS).contains(name)
            && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            if(current!=null && current.visible && current.camera!=null && current.dialogs==0)
                current.action(name);
            else if(current==null || !current.visible)
                startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
        overridePendingTransition(0,0);
    }
}

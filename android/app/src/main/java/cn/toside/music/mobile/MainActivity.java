// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
package cn.toside.music.mobile;

import com.reactnativenavigation.NavigationActivity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import com.pico.spatial.ui.platform.stub.delegate.SpatialActivityDelegate;

public class MainActivity extends NavigationActivity {
    private FrameLayout reactContent;
    private SpatialActivityDelegate spatial;

    @Override
    protected void addDefaultSplashLayout() {
        reactContent = new FrameLayout(this);
        // RNN removes this first child once the JS root is ready.
        reactContent.addView(new View(this));
    }

    @Override
    public FrameLayout navigationContent() {
        return reactContent;
    }

    @Override
    public void onNewIntent(Intent intent) {
        // singleTask can receive another VIEW while the RN root or agreement
        // is still loading. Linking.getInitialURL must see the latest intent.
        setIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction())) {
            cn.toside.music.mobile.xr.SpatialEntry.expandPlayer();
        }
        super.onNewIntent(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isFinishing()) return;
        spatial = SpatialActivityDelegate.Companion.newInstance(this);
        spatial.setSpatialContent();
    }
}

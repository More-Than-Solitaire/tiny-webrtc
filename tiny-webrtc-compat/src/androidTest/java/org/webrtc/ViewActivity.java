package org.webrtc;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.util.concurrent.CompletableFuture;

/** An app's screen, for the tests to put renderers on */
public class ViewActivity extends Activity {
  /** What's on it; only used on the main thread */
  FrameLayout root;

  /** Has what the user, or a test, answered to what this asked last */
  final CompletableFuture<Intent> answer = new CompletableFuture<>();

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    answer.complete(result == RESULT_OK ? data : null);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    requestWindowFeature(Window.FEATURE_NO_TITLE);
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    root = new FrameLayout(this);
    // no test picture has it
    root.setBackgroundColor(Color.GRAY);
    setContentView(root);
  }
}

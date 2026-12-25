package org.webrtc.compare;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

/** Has a {@link Peer} for a test in the other flavor's process: each message is an order for it, and its events go back as messages */
public class PeerService extends Service {
  /** The key of an order's or an event's words */
  public static final String WORDS = "words";

  /** The peer of the test that runs, or null before its first order */
  private Peer peer;

  @Override
  public IBinder onBind(Intent intent) {
    return new Messenger(new Handler(Looper.getMainLooper(), message -> {
      String[] order = message.getData().getStringArray(WORDS);
      Messenger to = message.replyTo;
      if (peer == null) peer = new Peer(this, event -> send(to, null, event));
      peer.run(order);
      if (order[0].equals("dispose")) peer = null;
      return true;
    })).getBinder();
  }

  /** Sends {@code words} to {@code to}, whose answers go to {@code back}, or nowhere if that's null */
  public static void send(Messenger to, Messenger back, String... words) {
    Message message = Message.obtain();
    Bundle data = new Bundle();
    data.putStringArray(WORDS, words);
    message.setData(data);
    message.replyTo = back;
    try {
      to.send(message);
    } catch (RemoteException e) {
      throw new IllegalStateException("The other app has ended", e);
    }
  }
}

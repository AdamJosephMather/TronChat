package com.tron.chat;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.firebase.messaging.RemoteMessage;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PushRefreshTest {
    static class BoundPushService extends PushService {
        void bind(Context context) { attachBaseContext(context); }
    }
    static class FakeServer implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        final AtomicInteger historyRequests = new AtomicInteger();
        volatile int count = 1;
        FakeServer() throws Exception {
            Thread thread = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket client = socket.accept(); client.setSoTimeout(5000);
                        try (client) {
                            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                            String request = in.readLine(), line; int length = 0;
                            while ((line = in.readLine()) != null && !line.isEmpty())
                                if (line.toLowerCase().startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
                            for (int i=0; i<length; i++) if (in.read() < 0) break;
                            String result = "{\"ok\":true}";
                            if (request.contains("/v1/status")) result = "{\"protocol\":1,\"state\":\"idle\"}";
                            if (request.contains("/v1/messages")) {
                                historyRequests.incrementAndGet();
                                int after = Integer.parseInt(request.split("after=")[1].split("&")[0]);
                                JSONArray messages = new JSONArray();
                                for (int id=after+1; id<=count; id++) messages.put(new JSONObject().put("id",id)
                                    .put("role",id==1 ? "user":"assistant").put("text","Message "+id).put("image",JSONObject.NULL).put("created",1));
                                result = new JSONObject().put("state","idle").put("messages",messages).toString();
                            }
                            byte[] body = result.getBytes(StandardCharsets.UTF_8);
                            OutputStream out = client.getOutputStream();
                            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                            out.write(body); out.flush();
                        }
                    } catch (Exception error) { if (!socket.isClosed()) throw new RuntimeException(error); }
                }
            });
            thread.setDaemon(true); thread.start();
        }
        public void close() throws Exception { socket.close(); }
    }
    static void await(BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis()+7000;
        while (!condition.getAsBoolean() && System.currentTimeMillis()<end) Thread.sleep(50);
        assertTrue("Expected state was not reached",condition.getAsBoolean());
    }
    @Test public void foregroundPushRefreshesAndBackgroundHasNoPollingService() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (android.os.Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().getUiAutomation()
            .grantRuntimePermission(context.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
        Store.prefs(context).edit().clear().commit();
        try (FakeServer server = new FakeServer()) {
            Store.credentials(context,"http://127.0.0.1:"+server.socket.getLocalPort(),"instrumentation-test-password");
            Store.prefs(context).edit().putBoolean("enabled",true).commit();
            try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
                await(() -> Store.prefs(context).getLong("cursor",0)==1);
                int idleRequests = server.historyRequests.get();
                Thread.sleep(1200);
                assertEquals("No idle foreground polling",idleRequests,server.historyRequests.get());

                server.count=2;
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    BoundPushService service = new BoundPushService(); service.bind(context);
                    service.onMessageReceived(new RemoteMessage.Builder("test").addData("message_id","2").build());
                });
                await(() -> Store.prefs(context).getLong("cursor",0)==2);
                assertEquals("Message 2", Store.history(context).getJSONObject(1).getString("text"));

                scenario.moveToState(Lifecycle.State.CREATED);
                await(() -> !MainActivity.visible);
                int stoppedRequests=server.historyRequests.get(); server.count=3;
                Thread.sleep(1500);
                assertEquals("No background polling",stoppedRequests,server.historyRequests.get());
                assertEquals(2,Store.prefs(context).getLong("cursor",0));
                scenario.moveToState(Lifecycle.State.RESUMED);
                await(() -> Store.prefs(context).getLong("cursor",0)==3);

                PackageInfo info=context.getPackageManager().getPackageInfo(context.getPackageName(),PackageManager.GET_SERVICES | PackageManager.GET_PERMISSIONS);
                for (android.content.pm.ServiceInfo service : info.services) assertFalse(service.name.endsWith(".ChatService"));
                for (String permission : info.requestedPermissions) assertFalse(permission.startsWith("android.permission.FOREGROUND_SERVICE"));
            }
        } finally { Store.prefs(context).edit().clear().commit(); }
    }

    static android.view.View described(android.view.View view, String description) {
        if (description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int i=0; i<group.getChildCount(); i++) {
                android.view.View result = described(group.getChildAt(i),description);
                if (result != null) return result;
            }
        }
        return null;
    }

    @Test public void attachmentButtonRemovesImageAndCancelsPendingDecode() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (android.os.Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().getUiAutomation()
            .grantRuntimePermission(context.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
        Store.prefs(context).edit().clear().commit();
        File photo = new File(context.getCacheDir(),"attachment-test.png");
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(64,64,android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(android.graphics.Color.BLUE);
        try (FileOutputStream out = new FileOutputStream(photo)) { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out); }
        bitmap.recycle();
        try (FakeServer server = new FakeServer()) {
            Store.credentials(context,"http://127.0.0.1:"+server.socket.getLocalPort(),"instrumentation-test-password");
            Store.prefs(context).edit().putBoolean("enabled",true).commit();
            try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
                await(() -> Store.prefs(context).getLong("cursor",0)==1);
                scenario.onActivity(activity -> {
                    android.view.View content=activity.findViewById(android.R.id.content);
                    assertEquals("+",((android.widget.TextView)described(content,"Attach image")).getText().toString());
                    activity.onActivityResult(10,android.app.Activity.RESULT_OK,
                        new android.content.Intent().setData(android.net.Uri.fromFile(photo)));
                    android.widget.TextView remove=(android.widget.TextView)described(content,"Remove attached image");
                    assertEquals("✕",remove.getText().toString());
                    remove.performClick(); // Cancel before a decode callback can run on this thread.
                    assertNotNull(described(content,"Attach image"));
                });
                Thread.sleep(500);
                scenario.onActivity(activity -> {
                    assertNotNull(described(activity.findViewById(android.R.id.content),"Attach image"));
                    activity.onActivityResult(10,android.app.Activity.RESULT_OK,
                        new android.content.Intent().setData(android.net.Uri.fromFile(photo)));
                });
                // Allow a normal decode to finish, then remove the ready image too.
                Thread.sleep(500); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                scenario.onActivity(activity -> {
                    android.view.View content=activity.findViewById(android.R.id.content);
                    assertTrue(described(content,"Remove attached image").performClick());
                    assertEquals("+",((android.widget.TextView)described(content,"Attach image")).getText().toString());
                });
            }
        } finally { Store.prefs(context).edit().clear().commit(); photo.delete(); }
    }
}

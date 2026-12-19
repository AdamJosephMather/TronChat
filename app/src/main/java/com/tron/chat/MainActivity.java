package com.tron.chat;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

public class MainActivity extends Activity {
    static volatile boolean visible;
    private final int navy = 0xff030d16, pale = 0xffb6e5fa, muted = 0xff8da6b7;
    // Cached (not fixed): one stalled upload or image download on a dying mobile
    // link must never starve the pool and freeze the send button for good.
    private final ExecutorService network = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "tron-network"); thread.setDaemon(true); return thread;
    });
    private final Map<String, Bitmap> images = Collections.synchronizedMap(new LinkedHashMap<String, Bitmap>(32, .75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 24; }
    });
    private LinearLayout root, bubbles, attachment;
    private ScrollView scroll;
    private EditText input;
    private TextView state, send, attachmentText, attachmentButton;
    private byte[] pendingImage;
    private boolean preparingImage;
    private int attachmentGeneration;
    private boolean sending;
    private Api.Job sendJob;
    private JSONObject retryPayload;
    private long rendered = -1;
    private String renderedStatus = "";
    private ChatSync sync;
    private boolean watchingNetwork;
    private final android.net.ConnectivityManager.NetworkCallback networkChanges =
            new android.net.ConnectivityManager.NetworkCallback() {
        private android.net.Network validated;
        @Override public void onLost(android.net.Network network) {
            if (network.equals(validated)) validated = null;
        }
        @Override public void onCapabilitiesChanged(android.net.Network network,
                android.net.NetworkCapabilities capabilities) {
            if (capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    && !network.equals(validated)) {
                validated = network;
                sync.request();
            }
        }
    };
    private final BroadcastReceiver updates = new BroadcastReceiver() {
        public void onReceive(Context c, Intent intent) { if (sync != null) sync.request(); }
    };
    private int dp(float n) { return (int)(getResources().getDisplayMetrics().density*n+.5f); }
    private GradientDrawable rounded(int color, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke); return d;
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color); return t;
    }
    private LinearLayout.LayoutParams size(int w, int h) { return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h)); }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
        getWindow().setStatusBarColor(Color.TRANSPARENT); getWindow().setNavigationBarColor(navy);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setStatusBarContrastEnforced(false);
        androidx.core.view.WindowInsetsControllerCompat bars = new androidx.core.view.WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(false); bars.setAppearanceLightNavigationBars(false);
        Notifications.channels(this);
        sync = new ChatSync(this, () -> runOnUiThread(() -> { if (!isDestroyed()) refresh(); }));
        layout();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        if (Store.url(this).isEmpty()) root.post(() -> settings(true));
        else if (Store.prefs(this).getBoolean("enabled", true)) connect();
        initFirebase();
    }
    private void layout() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(navy);
        root.setPadding(0, 0, 0, dp(10));
        state = text("Your private connection", 10, muted); state.setSingleLine(true);
        state.setEllipsize(android.text.TextUtils.TruncateAt.END);
        state.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); state.setPadding(dp(16), 0, dp(16), 0);
        state.setContentDescription("Chat status; tap to refresh"); state.setOnClickListener(v -> { if (ChatSync.needsCredentials) settings(false); else sync.request(); });

        final int headerHeight = 152;
        FrameLayout chatArea = new FrameLayout(this);
        scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        // Reserve room at the start of history, but let older messages draw
        // through that padding and underneath the stationary header on scroll.
        scroll.setPadding(dp(16), dp(headerHeight + 20), dp(16), dp(12));
        scroll.setVerticalScrollBarEnabled(false);
        bubbles = new LinearLayout(this); bubbles.setOrientation(LinearLayout.VERTICAL); bubbles.setGravity(Gravity.BOTTOM);
        scroll.addView(bubbles, new ScrollView.LayoutParams(-1, -1));
        chatArea.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout header = new FrameLayout(this);
        final int headerColor = 0xa6030d16; // 166 / 255 = 65% opaque.
        View statusScrim = new View(this); statusScrim.setBackgroundColor(headerColor);
        FrameLayout.LayoutParams statusScrimSize = new FrameLayout.LayoutParams(-1, 0, Gravity.TOP);
        header.addView(statusScrim, statusScrimSize);
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{headerColor, 0x00030d16}));
        FrameLayout.LayoutParams fadeSize = new FrameLayout.LayoutParams(-1, dp(headerHeight + 8), Gravity.TOP);
        header.addView(fade, fadeSize);
        ImageView wordmark = new ImageView(this); wordmark.setImageResource(R.drawable.tron_wordmark);
        wordmark.setScaleType(ImageView.ScaleType.FIT_CENTER); wordmark.setContentDescription("TRON");
        FrameLayout.LayoutParams wordmarkSize = new FrameLayout.LayoutParams(dp(136f * 2 / 3), dp(40), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wordmarkSize.topMargin = dp(8); header.addView(wordmark, wordmarkSize);
        TextView gear = text("⚙", 20, muted); gear.setGravity(Gravity.CENTER); gear.setContentDescription("Connection settings");
        gear.setOnClickListener(v -> settings(false));
        FrameLayout.LayoutParams gearSize = new FrameLayout.LayoutParams(dp(48), dp(40), Gravity.TOP | Gravity.END);
        gearSize.topMargin = dp(8); gearSize.setMarginEnd(dp(16)); header.addView(gear, gearSize);
        FrameLayout.LayoutParams headerSize = new FrameLayout.LayoutParams(-1, dp(headerHeight + 8), Gravity.TOP);
        chatArea.addView(header, headerSize);
        root.addView(chatArea, new LinearLayout.LayoutParams(-1, 0, 1));
        attachment = new LinearLayout(this); attachment.setGravity(Gravity.CENTER_VERTICAL); attachment.setPadding(dp(14), dp(8), dp(8), dp(8));
        attachment.setBackground(rounded(0xff122737, 0, 16)); attachment.setVisibility(View.GONE);
        attachmentText = text("Image attached", 13, pale); attachment.addView(attachmentText, new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams attachmentSize = size(-1,-2); attachmentSize.setMargins(dp(16),0,dp(16),0);
        root.addView(attachment, attachmentSize);
        LinearLayout.LayoutParams stateSize = size(-1,24); stateSize.setMargins(dp(16),0,dp(16),0);
        root.addView(state, stateSize);
        LinearLayout composer = new LinearLayout(this); composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(4),dp(5),dp(7),dp(5)); composer.setBackground(rounded(0xff102230, 0xff78b6d2, 32));
        attachmentButton = text("+", 30, pale); attachmentButton.setGravity(Gravity.CENTER); attachmentButton.setContentDescription("Attach image");
        attachmentButton.setOnClickListener(v -> { if (!sending) { if (pendingImage != null || preparingImage) clearAttachment(); else pickImage(); } });
        composer.addView(attachmentButton,size(42,48));
        input = new EditText(this); input.setTextSize(17); input.setTextColor(Color.WHITE); input.setHintTextColor(muted);
        input.setHint("Message Tron"); input.setBackgroundColor(Color.TRANSPARENT); input.setMaxLines(5);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        send = text("➤",25,navy); send.setGravity(Gravity.CENTER); send.setBackground(rounded(pale,0,28)); send.setContentDescription("Send message");
        send.setOnClickListener(v -> send()); composer.addView(send,size(44,44));
        LinearLayout.LayoutParams composerSize = size(-1,-2); composerSize.setMargins(dp(16),0,dp(16),0);
        root.addView(composer, composerSize);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            androidx.core.graphics.Insets ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, 0, safe.right, dp(10) + Math.max(safe.bottom, ime.bottom));
            // Messages extend to y=0. Only interactive header controls are
            // inset; the 65% scrim stays constant throughout the status bar.
            statusScrimSize.height = safe.top; statusScrim.setLayoutParams(statusScrimSize);
            fadeSize.topMargin = safe.top; fade.setLayoutParams(fadeSize);
            wordmarkSize.topMargin = safe.top + dp(8); wordmark.setLayoutParams(wordmarkSize);
            gearSize.topMargin = safe.top + dp(8); gear.setLayoutParams(gearSize);
            headerSize.height = safe.top + dp(headerHeight + 8); header.setLayoutParams(headerSize);
            scroll.setPadding(dp(16), safe.top + dp(headerHeight + 20), dp(16), dp(12));
            return insets;
        });
        setContentView(root); androidx.core.view.ViewCompat.requestApplyInsets(root);
        refresh();
    }
    private void refresh() {
        String status = Store.url(this).isEmpty() ? "Add your server to begin" : ChatSync.status;
        if (!Store.url(this).isEmpty() && !Store.prefs(this).getBoolean("enabled", false)) status = "Disconnected";
        if (status.equals("idle")) status = "Connected · ready when you are";
        else if (status.equals("thinking")) status = "Tron is thinking…";
        else if (status.equals("running")) status = "Tron is working…";
        state.setText(status);
        long cursor = Store.prefs(this).getLong("cursor", 0);
        if (cursor == rendered && renderedStatus.equals(status)) return;
        boolean atBottom = scroll.getChildCount() == 0 || scroll.getChildAt(0).getHeight() - scroll.getHeight() - scroll.getScrollY() < dp(130);
        boolean changed = cursor != rendered; rendered = cursor; renderedStatus = status;
        if (!changed) return;
        bubbles.removeAllViews();
        JSONArray history = Store.history(this);
        if (history.length() == 0) {
            LinearLayout welcome = new LinearLayout(this); welcome.setOrientation(LinearLayout.VERTICAL); welcome.setGravity(Gravity.CENTER);
            TextView hello = text("What are we working on today?",25,Color.WHITE); hello.setGravity(Gravity.CENTER); hello.setPadding(dp(20),dp(20),dp(20),dp(12)); welcome.addView(hello);
            TextView hint = text("A direct line to your Tron.",14,muted); hint.setGravity(Gravity.CENTER); welcome.addView(hint);
            bubbles.addView(welcome,new LinearLayout.LayoutParams(-1,0,1));
        } else for (int i=0;i<history.length();i++) {
            try { bubble(history.getJSONObject(i)); } catch (Exception ignored) { }
        }
        if (atBottom || history.length() <= 1) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }
    private void bubble(JSONObject message) throws Exception {
        boolean user = "user".equals(message.getString("role"));
        LinearLayout row = new LinearLayout(this); row.setGravity(user ? Gravity.END : Gravity.START);
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(18),dp(14),dp(18),dp(12));
        card.setBackground(rounded(user ? pale : 0xff122634, user ? 0 : 0xff7ab7d0, 26));
        int width = Math.min(getResources().getDisplayMetrics().widthPixels-dp(72), dp(480));
        String imagePath = message.optString("image", "");
        if (!imagePath.isEmpty() && !imagePath.equals("null")) {
            ImageView image = new ImageView(this); image.setContentDescription("Attached image; tap to enlarge");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setBackground(rounded(0xff1c394a,0,16));
            card.addView(image,new LinearLayout.LayoutParams(width-dp(36),dp(190))); loadImage(image,imagePath);
            image.setOnClickListener(v -> {
                Bitmap bitmap = image.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable)image.getDrawable()).getBitmap() : null; if (bitmap == null) return;
                ImageView full = new ImageView(this); full.setImageBitmap(bitmap); full.setAdjustViewBounds(true);
                new AlertDialog.Builder(this).setView(full).setPositiveButton("Close",null).show();
            });
        }
        String content = message.optString("text", "");
        if (!content.isEmpty()) {
            TextView body = text(content,18,user ? navy : Color.WHITE); body.setTextIsSelectable(true); body.setLineSpacing(dp(3),1);
            if (!imagePath.isEmpty() && !imagePath.equals("null")) body.setPadding(0,dp(12),0,0);
            card.addView(body,size(-1,-2));
        }
        TextView time = text(new java.text.SimpleDateFormat("h:mm a",Locale.getDefault()).format(new Date((long)(message.getDouble("created")*1000))),10,user ? 0xff345c72 : muted);
        time.setGravity(Gravity.END); time.setPadding(0,dp(8),0,0); card.addView(time);
        row.addView(card,new LinearLayout.LayoutParams(width,-2)); LinearLayout.LayoutParams lp=size(-1,-2); lp.bottomMargin=dp(16); bubbles.addView(row,lp);
    }
    private void loadImage(ImageView target, String path) {
        Bitmap bitmap = images.get(path); if (bitmap != null) { target.setImageBitmap(bitmap); return; }
        target.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                if (target.getGlobalVisibleRect(new Rect())) {
                    target.getViewTreeObserver().removeOnPreDrawListener(this);
                    fetchImage(target, path);
                }
                return true;
            }
        });
    }
    private void fetchImage(ImageView target, String path) {
        network.execute(() -> {
            try { byte[] data=Api.request(Store.url(this),Store.password(this),path,null);
                BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize=2;
                Bitmap decoded = BitmapFactory.decodeByteArray(data,0,data.length,options);
                if (decoded != null) { images.put(path,decoded); runOnUiThread(() -> target.setImageBitmap(decoded)); }
            } catch (Exception e) { runOnUiThread(() -> { target.setContentDescription("Image unavailable; reconnect and reopen the chat"); }); }
        });
    }
    private void pickImage() {
        if (sending) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent,10);
    }
    private void updateAttachmentButton() {
        boolean attached = pendingImage != null || preparingImage;
        attachmentButton.setText(attached ? "✕" : "+"); attachmentButton.setTextSize(attached ? 24 : 30);
        attachmentButton.setContentDescription(attached ? "Remove attached image" : "Attach image");
    }
    private void clearAttachment() {
        attachmentGeneration++; pendingImage = null; preparingImage = false; retryPayload = null;
        attachment.setVisibility(View.GONE); updateAttachmentButton();
    }
    @Override protected void onActivityResult(int req,int result,Intent data) {
        super.onActivityResult(req,result,data);
        if (req != 10 || result != RESULT_OK || data == null) return;
        Uri uri = data.getData(); final int generation = ++attachmentGeneration;
        preparingImage = true; pendingImage = null; retryPayload = null;
        attachmentText.setText("Preparing image…"); attachment.setVisibility(View.VISIBLE); updateAttachmentButton();
        network.execute(() -> {
            try {
                BitmapFactory.Options options=new BitmapFactory.Options(); options.inJustDecodeBounds=true;
                try (InputStream stream=getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(stream,null,options); }
                if (options.outWidth <= 0) throw new IOException("Unsupported image");
                options.inSampleSize=1;
                while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize > 2000) options.inSampleSize*=2;
                options.inJustDecodeBounds=false; Bitmap bitmap;
                try (InputStream stream=getContentResolver().openInputStream(uri)) { bitmap=BitmapFactory.decodeStream(stream,null,options); }
                if (bitmap == null) throw new IOException("Cannot open image");
                try (InputStream stream=getContentResolver().openInputStream(uri)) {
                    android.media.ExifInterface exif=new android.media.ExifInterface(stream);
                    int orientation=exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1);
                    Matrix matrix=new Matrix();
                    switch (orientation) {
                        case 2: matrix.setScale(-1,1); break;
                        case 3: matrix.setRotate(180); break;
                        case 4: matrix.setScale(1,-1); break;
                        case 5: matrix.setRotate(90); matrix.postScale(-1,1); break;
                        case 6: matrix.setRotate(90); break;
                        case 7: matrix.setRotate(270); matrix.postScale(-1,1); break;
                        case 8: matrix.setRotate(270); break;
                    }
                    if (!matrix.isIdentity()) {
                        Bitmap rotated=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),matrix,true);
                        if (rotated!=bitmap) bitmap.recycle(); bitmap=rotated;
                    }
                } catch (IOException ignored) { }
                ByteArrayOutputStream out=new ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.JPEG,88,out); bitmap.recycle();
                byte[] bytes=out.toByteArray(); if (bytes.length > 8*1024*1024) throw new IOException("Image must be under 8 MB");
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != attachmentGeneration) return;
                    pendingImage=bytes; preparingImage=false; attachmentText.setText("Image attached"); updateAttachmentButton();
                });
            } catch (Exception e) { runOnUiThread(() -> {
                if (isDestroyed() || generation != attachmentGeneration) return;
                clearAttachment(); toast("Could not attach image: "+e.getMessage());
            }); }
        });
    }
    private void send() {
        if (sending) { if (sendJob != null) { sendJob.cancel(); toast("Cancelling send — your draft is kept"); } return; }
        if (preparingImage) { toast("Wait for the image to finish preparing, or tap X to remove it."); return; }
        if (Store.url(this).isEmpty()) { settings(true); return; }
        String text=input.getText().toString().trim();
        if (text.isEmpty() && pendingImage == null) return;
        if (text.length()>32000) { toast("Message must be under 32000 characters"); return; }
        try {
            String image=pendingImage == null ? "" : android.util.Base64.encodeToString(pendingImage,android.util.Base64.NO_WRAP);
            if (retryPayload == null || !text.equals(retryPayload.optString("text")) || !image.equals(retryPayload.optString("image")))
                retryPayload=new JSONObject().put("text",text).put("image",image).put("client_id",UUID.randomUUID().toString());
            JSONObject payload=retryPayload; sending=true; send.setText("…"); input.setEnabled(false); attachmentButton.setEnabled(false);
            final Api.Job job=new Api.Job(); sendJob=job;
            network.execute(() -> {
                try {
                    Api.json(this,"/v1/messages",payload,job);
                    runOnUiThread(() -> { if (isDestroyed()) return; input.setText(""); clearAttachment(); finishSend(); sync.request(); scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN)); });
                } catch (Exception e) { runOnUiThread(() -> { finishSend();
                    if (job.isCancelled()) { toast("Send cancelled — draft kept."); return; }
                    if (isDestroyed() || isFinishing()) { toast(String.valueOf(e.getMessage())); return; }
                    new AlertDialog.Builder(this).setTitle("Message wasn't confirmed")
                    .setMessage((e.getMessage() == null ? ConnectionErrors.diagnostic("Sending message", e) : e.getMessage())
                            + "\n\nYour draft is kept. Tap send to retry safely.")
                    .setNeutralButton("Copy details", (dialog, which) -> {
                        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tron error",
                                ConnectionErrors.diagnostic("Tron 1.8.2 send failure", e)));
                        toast("Error details copied");
                    }).setPositiveButton("OK",null).show(); }); }
            });
        } catch (Exception e) { toast(e.getMessage()); }
    }
    private void finishSend() { sending=false; sendJob=null; send.setText("➤"); input.setEnabled(true); attachmentButton.setEnabled(true); }
    private void settings(boolean first) {
        if (sending) { toast("Wait for the message to finish sending"); return; }
        LinearLayout form=new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(24),dp(8),dp(24),0);
        TextView intro=text("Connect directly to your Tron server. Use HTTPS for your DuckDNS address.",14,muted); form.addView(intro);
        EditText url=new EditText(this); url.setSingleLine(true); url.setHint("https://your-server.example:8766"); url.setText(Store.url(this));
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI); form.addView(url);
        EditText password=new EditText(this); password.setSingleLine(true); password.setHint("Server-generated password");
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        try { password.setText(Store.password(this)); } catch (Exception ignored) { }
        form.addView(password);
        boolean firebaseConfigured=getResources().getIdentifier("google_app_id","string",getPackageName())!=0;
        TextView explanation=text(firebaseConfigured ? "Firebase delivers new-message alerts. No permanent connection or ongoing notification is needed. Tap the chat status to refresh manually." : "Open the app to refresh messages. Background alerts require Firebase configuration.",12,muted); explanation.setPadding(0,dp(12),0,0); form.addView(explanation);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connect to Tron").setView(form).setPositiveButton("Connect",null)
            .setNegativeButton(first ? "Later" : "Cancel",null).setNeutralButton("Disconnect",(d,w) -> {
                disconnect();
            }).create();
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            String address=url.getText().toString().trim().replaceAll("/+$","");
            String secret=password.getText().toString().trim();
            try {
                URI parsed=new URI(address);
                if (parsed.getHost()==null || !("https".equals(parsed.getScheme()) || "http".equals(parsed.getScheme())) || parsed.getRawUserInfo()!=null || parsed.getRawQuery()!=null || parsed.getFragment()!=null)
                    throw new Exception("Enter a full http:// or https:// server URL");
                if (secret.isEmpty()) throw new Exception("Enter the password generated by the server plugin");
                Runnable validate=() -> validateConnection(dialog,address,secret);
                if ("http".equals(parsed.getScheme())) new AlertDialog.Builder(this).setTitle("Unencrypted connection")
                    .setMessage("HTTP sends your password and messages without encryption. Use it only on your trusted local network. Continue?")
                    .setPositiveButton("Connect over HTTP",(a,b) -> validate.run()).setNegativeButton("Cancel",null).show();
                else validate.run();
            } catch (Exception e) { toast(e.getMessage()); }
        })); dialog.show();
    }
    private void validateConnection(AlertDialog dialog,String url,String password) {
        dialog.getButton(-1).setEnabled(false); dialog.getButton(-1).setText("Connecting…");
        network.execute(() -> {
            try {
                JSONObject response=new JSONObject(new String(Api.request(url,password,"/v1/status",null),java.nio.charset.StandardCharsets.UTF_8));
                if (response.optInt("protocol")!=1) throw new IOException("This server is not a compatible Tron server");
                runOnUiThread(() -> {
                    try {
                        sync.stop(); Store.credentials(this,url,password); images.clear(); rendered=-1;
                        connect(); initFirebase(); dialog.dismiss(); refresh();
                    } catch (Exception e) { toast("Could not store credentials: "+e.getMessage()); }
                });
            } catch (Exception e) { runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                dialog.getButton(-1).setEnabled(true); dialog.getButton(-1).setText("Connect");
                new AlertDialog.Builder(this).setTitle("Connection failed").setMessage(e.getMessage()).setPositiveButton("OK",null).show();
            }); }
        });
    }
    private void connect() {
        Store.prefs(this).edit().putBoolean("enabled",true).apply(); ChatSync.status="Refreshing…";
        if (visible) sync.start();
    }
    private void disconnect() {
        sync.stop();
        String base = Store.url(this), token = Store.prefs(this).getString("fcm_token", "");
        String secret;
        try { secret = Store.password(this); } catch (Exception ignored) { secret = ""; }
        Store.forgetPassword(); ChatSync.needsCredentials=false;
        Store.prefs(this).edit().putBoolean("enabled",false).apply(); ChatSync.status="Disconnected"; refresh();
        final String password = secret;
        if (!base.isEmpty() && !token.isEmpty()) network.execute(() -> {
            try { Api.request(base,password,"/v1/devices/unregister",new JSONObject().put("token",token)); }
            catch (Exception ignored) { }
        });
        try { FirebaseMessaging.getInstance().setAutoInitEnabled(false); FirebaseMessaging.getInstance().deleteToken(); }
        catch (Exception ignored) { }
    }
    private void initFirebase() {
        try {
            FirebaseApp app=FirebaseApp.initializeApp(this);
            if (app==null) return;
            boolean enabled=Store.prefs(this).getBoolean("enabled",false);
            FirebaseMessaging.getInstance().setAutoInitEnabled(enabled);
            if (!enabled) return;
            FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
                if (isDestroyed()) return;
                Store.prefs(this).edit().putString("fcm_token",token).apply();
                if (!Store.url(this).isEmpty() && Store.prefs(this).getBoolean("enabled",false)) network.execute(() -> { try { Api.json(this,"/v1/devices",new JSONObject().put("token",token)); } catch (Exception ignored) { } });
            });
        } catch (Exception ignored) { }
    }
    private void toast(String value) { Toast.makeText(this,value,Toast.LENGTH_LONG).show(); }
    @Override protected void onStart() {
        super.onStart(); visible=true;
        androidx.core.content.ContextCompat.registerReceiver(this, updates, new IntentFilter("com.tron.chat.UPDATE"), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        if (!Store.url(this).isEmpty() && Store.prefs(this).getBoolean("enabled",false)) sync.start();
        try {
            getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(networkChanges);
            watchingNetwork = true;
        } catch (RuntimeException ignored) { }
        refresh(); getSystemService(NotificationManager.class).cancel(2); getSystemService(NotificationManager.class).cancel("tron_messages",0);
    }
    @Override protected void onStop() {
        if (watchingNetwork) {
            getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(networkChanges);
            watchingNetwork = false;
        }
        visible=false; sync.stop(); unregisterReceiver(updates); super.onStop(); }
    @Override protected void onDestroy() { sync.close(); network.shutdown(); super.onDestroy(); }
}

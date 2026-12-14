package cn.tongwang.cam;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.InputType;
import android.text.InputFilter;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements TextureView.SurfaceTextureListener, Lens.Listener {
    private static final int BG=0xff0e1218, CARD=0xff191f28, WHITE=0xfff1f5f8,
        MUTED=0xffa5b2bf, AQUA=0xff65edd2, DIM=0xff163733, WARN=0xffffad9d;
    private static final int MATCH=-1, WRAP=-2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private StreamServer server;
    private WifiLan network;
    private Lens lens;
    private PinStore pins;
    private TextView mode;
    private boolean saving;
    private int revision, rotation, frameWidth=16,frameHeight=9;
    private boolean resumed, active, ready, front, both=true, wantStart, denied;
    private LinearLayout layout,body,controls,standby;
    private FrameLayout preview;
    private TextureView texture;
    private TextView badge,localStatus,swap,address,code,action,notice,standbyTitle,standbySub;
    private View details;
    private String hint="";
    private int viewers=-1;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        lens=new Lens(this);
        pins=new PinStore(this);
        createViews();
        arrange();
        refresh();
    }

    private void createViews() {
        layout=column(); layout.setBackgroundColor(BG);
        LinearLayout header = row();
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_launcher);
        header.addView(mark,lp(36,36));
        TextView title=label("同网相机",21,WHITE,true);
        title.setPadding(dp(10),0,0,0);
        header.addView(title,new LinearLayout.LayoutParams(0,MATCH,1));
        badge=label("",12,AQUA,true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(12),0,dp(12),0);
        header.addView(badge,lp(WRAP,30));
        layout.addView(header,lp(MATCH,44));
        body=column();
        layout.addView(body,new LinearLayout.LayoutParams(MATCH,0,1));

        preview=new FrameLayout(this);
        preview.setBackground(round(0xff06090d,20,0xff27313c));
        preview.setClipToOutline(true);
        texture=new TextureView(this);
        texture.setSurfaceTextureListener(this);
        preview.addView(texture,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
        preview.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fitPreview());
        standby=column(); standby.setGravity(Gravity.CENTER);
        standby.setBackgroundColor(0xff10171f);
        standby.addView(new Finder(),lp(96,80));
        standbyTitle=label("",19,WHITE,true); standbyTitle.setGravity(Gravity.CENTER);
        standby.addView(standbyTitle,lp(MATCH,38));
        standbySub=label("",13,MUTED,false); standbySub.setGravity(Gravity.CENTER);
        standby.addView(standbySub,lp(MATCH,28));
        preview.addView(standby,new FrameLayout.LayoutParams(MATCH,MATCH));
        localStatus=label("",12,WHITE,true);
        localStatus.setPadding(dp(10),0,dp(10),0);
        localStatus.setBackground(round(0xc926303a,15,0));
        FrameLayout.LayoutParams tag=new FrameLayout.LayoutParams(WRAP,dp(30),Gravity.LEFT|Gravity.TOP);
        tag.setMargins(dp(14),dp(14),0,0);
        preview.addView(localStatus,tag);
        swap=label("",14,WHITE,true); swap.setGravity(Gravity.CENTER);
        swap.setPadding(dp(16),0,dp(16),0);
        swap.setBackground(button(0xdc24303d,24));
        swap.setOnClickListener(v->switchLens());
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(WRAP,dp(46),Gravity.RIGHT|Gravity.BOTTOM);
        sp.setMargins(0,0,dp(14),dp(14));
        preview.addView(swap,sp);
        body.addView(preview);

        controls=column(); controls.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(controls);
        LinearLayout panel=column();
        panel.setBackground(round(CARD,18,0xff29323c));
        panel.setPadding(dp(16),dp(12),dp(16),dp(12));
        panel.addView(label("电脑浏览器地址",13,MUTED,false),lp(MATCH,22));
        address=label("",20,WHITE,true);
        address.setSingleLine(true); address.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT>=26) address.setAutoSizeTextTypeUniformWithConfiguration(12,20,1,TypedValue.COMPLEX_UNIT_SP);
        address.setOnClickListener(v->{
            if(server==null || !ready) return;
            ClipboardManager cm=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("浏览器地址",server.url()));
            if (Build.VERSION.SDK_INT<33) toast("已复制地址");
        });
        panel.addView(address,lp(MATCH,36));
        View line=new View(this); line.setBackgroundColor(0xff303a47);
        LinearLayout.LayoutParams lineParams=new LinearLayout.LayoutParams(MATCH,dp(1));
        lineParams.setMargins(0,dp(8),0,dp(6));
        panel.addView(line,lineParams);
        LinearLayout pass=row();
        mode=label("",14,AQUA,true);
        mode.setGravity(Gravity.CENTER);
        mode.setPadding(dp(10),0,dp(10),0);
        mode.setBackground(button(DIM,12));
        mode.setOnClickListener(v->editCode());
        pass.addView(mode,lp(WRAP,40));
        pass.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        code=label("",25,AQUA,true); code.setLetterSpacing(0.14f);
        code.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        code.setGravity(Gravity.CENTER_VERTICAL|Gravity.RIGHT);
        pass.addView(code,lp(WRAP,MATCH));
        panel.addView(pass,lp(MATCH,44));
        details=panel; controls.addView(details,lp(MATCH,WRAP));
        action=label("",18,BG,true); action.setGravity(Gravity.CENTER);
        action.setOnClickListener(v->{
            if (active) stopSharing("");
            else if (denied && !permitted()) {
                Intent open = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()));
                startActivity(open);
            } else if (!permitted()) {
                requestPermissions(new String[]{Manifest.permission.CAMERA},11);
            } else { wantStart=true; beginIfReady(); }
        });
        LinearLayout.LayoutParams act=lp(MATCH,54); act.topMargin=dp(14);
        controls.addView(action,act);
        notice=label("",12,MUTED,false); notice.setGravity(Gravity.CENTER); notice.setMaxLines(2);
        controls.addView(notice,lp(MATCH,42));
        setContentView(layout);
        if (Build.VERSION.SDK_INT>=30) {
            getWindow().setDecorFitsSystemWindows(false);
            layout.setOnApplyWindowInsetsListener((v,insets)->{
                Insets safe=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                layout.setPadding(dp(18)+safe.left,dp(8)+safe.top,dp(18)+safe.right,safe.bottom);
                return WindowInsets.CONSUMED;
            });
            layout.requestApplyInsets();
        } else layout.setPadding(dp(18),dp(8),dp(18),0);
    }

    private void arrange() {
        Configuration config=getResources().getConfiguration();
        boolean wide=config.orientation==Configuration.ORIENTATION_LANDSCAPE;
        int gap=dp(config.screenHeightDp<620?8:14);
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        LinearLayout.LayoutParams box = new LinearLayout.LayoutParams(wide?0:MATCH,wide?MATCH:0,1);
        box.setMargins(0,gap,wide?gap:0,wide?gap:0);
        preview.setLayoutParams(box);
        LinearLayout.LayoutParams opts = wide?
            new LinearLayout.LayoutParams(dp(Math.min(360,Math.max(252,(int)(config.screenWidthDp*0.43)))),MATCH)
            :new LinearLayout.LayoutParams(MATCH,WRAP);
        opts.topMargin=wide?0:gap;
        controls.setLayoutParams(opts);
        boolean compact=wide && config.screenHeightDp<360;
        action.getLayoutParams().height=dp(compact?44:54);
        notice.getLayoutParams().height=dp(compact?32:42);
        ((LinearLayout.LayoutParams)action.getLayoutParams()).topMargin=dp(compact?6:14);
        details.setPadding(dp(16),dp(compact?4:12),dp(16),dp(compact?4:12));
        layout.requestLayout();
    }

    private void fitPreview() {
        int w=preview.getWidth(), h=preview.getHeight();
        if (w==0 || h==0) return;
        float fit=Math.min((float)w/frameWidth,(float)h/frameHeight);
        ViewGroup.LayoutParams p=texture.getLayoutParams();
        int tw=Math.max(1,Math.round(frameWidth*fit)), th=Math.max(1,Math.round(frameHeight*fit));
        if (p.width!=tw || p.height!=th) {
            p.width=tw; p.height=th; texture.setLayoutParams(p);
        }
    }

    private void refresh() {
        boolean live=ready && server!=null;
        boolean wifi=network!=null;
        badge.setText(wifi?"Wi-Fi 已连接":"未连接 Wi-Fi");
        badge.setBackground(round(wifi?DIM:CARD,15,0));
        badge.setTextColor(wifi?AQUA:MUTED);
        localStatus.setText(live?(viewers>0?"●  "+viewers+" 个观看连接":"●  等待电脑连接"):(front?"前置镜头":"后置镜头"));
        localStatus.setTextColor(live?AQUA:WHITE);
        standby.setVisibility(live?View.GONE:View.VISIBLE);
        standbyTitle.setText(active?"正在打开摄像头":"摄像头已关闭");
        standbySub.setText(active?"请稍候":(!wifi?"请先连接家里的 Wi-Fi":"手机和电脑需在同一局域网"));
        swap.setVisibility(both&&(!active||ready)?View.VISIBLE:View.GONE);
        swap.setText(front?"↻  切到后置":"↻  切到前置");
        address.setText(live?server.url():(active?"正在获取地址…":"开始共享后显示"));
        address.setTextColor(live?WHITE:MUTED);
        mode.setText(pins.fixed()?"固定码  ▾":"随机码  ▾");
        mode.setContentDescription("访问码设置，当前"+(pins.fixed()?"固定码":"随机码"));
        mode.setEnabled(!saving && (!active || live));
        action.setEnabled(!saving);
        code.setText(live?server.code:"······");
        code.setTextColor(live?AQUA:MUTED);
        action.setText(active?"停止共享":(denied && !permitted()?"去设置允许相机":"开始共享"));
        action.setTextColor(active?WARN:BG);
        action.setBackground(button(active?0xff402724:AQUA,16));
        notice.setTextColor(hint.isEmpty()?MUTED:WARN);
        notice.setText(!hint.isEmpty()?hint:active?"保持应用在前台，锁屏或切出即停止":"轻触码类型可切换  ·  仅限可信 Wi-Fi");
    }

    private void editCode() {
        if (saving) return;
        boolean fixed=pins.fixed(), saved=pins.saved();
        LinearLayout box=column();
        box.setPadding(dp(22),dp(8),dp(22),0);
        RadioGroup group=new RadioGroup(this);
        RadioButton random=new RadioButton(this), keep=new RadioButton(this);
        random.setId(View.generateViewId()); keep.setId(View.generateViewId());
        random.setText("随机码"); keep.setText("固定码");
        group.setOrientation(LinearLayout.HORIZONTAL);
        group.addView(random,new RadioGroup.LayoutParams(0,dp(48),1));
        group.addView(keep,new RadioGroup.LayoutParams(0,dp(48),1));
        group.check(fixed?keep.getId():random.getId());
        box.addView(group,lp(MATCH,WRAP));
        TextView help=label("",14,MUTED,false);
        box.addView(help,lp(MATCH,WRAP));
        EditText entry=new EditText(this);
        entry.setSingleLine(true);
        entry.setSaveEnabled(false);
        entry.setInputType(InputType.TYPE_CLASS_NUMBER);
        entry.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        if (Build.VERSION.SDK_INT>=26) entry.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        entry.setHint(saved?"留空沿用原码，输入可修改":"请输入 6 位数字");
        entry.setTextSize(16);
        box.addView(entry,lp(MATCH,54));
        CheckBox forget=new CheckBox(this);
        forget.setText("同时删除已保存的固定码");
        box.addView(forget,lp(MATCH,48));
        if (active) {
            TextView tip=label("更改后会重新共享，电脑需要重新验证。",13,WARN,false);
            tip.setPadding(0,dp(8),0,0);
            box.addView(tip,lp(MATCH,WRAP));
        }
        Runnable redraw=()->{
            boolean f=keep.isChecked();
            help.setText(f?"只在本机保存。下次共享时继续使用，建议避免简单数字。":"每次开始共享时，自动生成新的 6 位数字。");
            entry.setVisibility(f?View.VISIBLE:View.GONE);
            forget.setVisibility(!f && saved?View.VISIBLE:View.GONE);
        };
        group.setOnCheckedChangeListener((g,id)->redraw.run());
        redraw.run();
        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle("访问码设置").setView(box)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            boolean next=keep.isChecked(), remove=!next && forget.isChecked();
            String value=next?entry.getText().toString():"";
            if (next && !(saved&&value.isEmpty()) && !value.matches("[0-9]{6}")) {
                entry.setError("请完整输入 6 位数字"); entry.requestFocus(); return;
            }
            dialog.dismiss();
            if (next==fixed && value.isEmpty() && !remove) return;
            boolean restart=active && (next!=fixed || !value.isEmpty());
            if (restart) stopSharing("");
            int id=revision;
            saving=true;
            refresh();
            io.execute(()->{
                try {
                    pins.save(next,value,remove);
                    handler.post(()->{
                        if (isDestroyed()) return;
                        saving=false; hint=""; refresh();
                        if (resumed) toast(next?"已启用固定码":remove?"已删除固定码":"已启用随机码");
                        if (restart && resumed && id==revision) { wantStart=true; beginIfReady(); }
                    });
                } catch (Exception e) {
                    handler.post(()->{
                        if (isDestroyed()) return;
                        saving=false; hint="保存失败，请重新设置或使用随机码"; refresh();
                    });
                }
            });
        });
    }

    private void beginIfReady() {
        if (!wantStart || !resumed || active || !texture.isAvailable() || !permitted()) return;
        wantStart=false;
        network=WifiLan.current(this);
        if (network==null) { hint="请连接具有内网 IPv4 地址的 Wi-Fi 再试"; refresh(); return; }
        int id=++revision;
        WifiLan target=network;
        hint=""; active=true; ready=false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
        io.execute(()->{
            try (InputStream src=getAssets().open("index.html")) {
                ByteArrayOutputStream html=new ByteArrayOutputStream();
                byte[] buf=new byte[4096]; int n;
                while ((n=src.read(buf))!=-1) html.write(buf,0,n);
                String fixedCode;
                try { fixedCode=pins.current(); }
                catch (Exception e) {
                    handler.post(()->{ if (id==revision) stopSharing("固定码读取失败，请重设或切换为随机码"); });
                    return;
                }
                StreamServer next = new StreamServer(target.ip,target.prefix,html.toByteArray(),fixedCode,
                    () -> handler.post(()->{ if (id==revision) stopSharing("网络已中断，请重新开始"); }));
                handler.post(()->{
                    if (id!=revision || !resumed || !texture.isAvailable()) { next.close(); return; }
                    server=next;
                    next.start();
                    startLens();
                });
            } catch (IOException | RuntimeException e) {
                handler.post(()->{ if (id==revision) stopSharing("无法开启局域网服务，请检查网络权限和 Wi-Fi"); });
            }
        });
    }

    private void startLens() {
        rotation = displayDegrees();
        ready=false;
        refresh();
        lens.start(texture.getSurfaceTexture(),front,rotation,server);
    }

    private void switchLens() {
        front=!front;
        if (ready && server!=null) startLens();
        else refresh();
    }

    private void stopSharing(String reason) {
        revision++;
        wantStart=false;
        active=ready=false; hint=reason; viewers=-1;
        lens.stop();
        StreamServer old=server; server=null;
        if (old!=null) old.close();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
    }

    @Override public void ready(boolean isFront, boolean canSwitch, int w, int h) {
        if (!active || !resumed || server==null) return;
        ready=true; front=isFront; both=canSwitch;
        frameWidth=w; frameHeight=h; fitPreview(); refresh();
    }
    @Override public void error(String message) { stopSharing(message); }

    private final Runnable poll=new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            WifiLan current=WifiLan.current(MainActivity.this);
            boolean change=network==null ? current!=null : !network.matches(current);
            network=current;
            if (change && active) stopSharing("Wi-Fi 网络已变化，共享已停止");
            else if (change) { hint=""; refresh(); }
            if (server!=null) {
                int count=server.count();
                if (count!=viewers) { viewers=count; refresh(); }
                int next=displayDegrees();
                if (rotation!=next) { rotation=next; lens.updateRotation(rotation); }
            }
            handler.postDelayed(this,1000);
        }
    };
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config); arrange();
        if (server!=null) { rotation=displayDegrees(); lens.updateRotation(rotation); }
    }
    @Override protected void onResume() {
        super.onResume(); resumed=true;
        if (permitted()) { denied=false; if(hint.contains("权限")) hint=""; }
        poll.run(); refresh(); beginIfReady();
    }
    @Override protected void onPause() {
        resumed=false;
        handler.removeCallbacks(poll);
        if (active) stopSharing("应用已离开前台，共享已停止");
        super.onPause();
    }
    @Override protected void onDestroy() {
        lens.destroy(); io.shutdownNow(); super.onDestroy();
    }
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results) {
        super.onRequestPermissionsResult(request,names,results);
        if (request!=11) return;
        if (permitted()) { wantStart=true; beginIfReady(); }
        else {
            denied=!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
            hint="共享画面需要相机权限，请允许后重试";
            refresh();
        }
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) { fitPreview(); beginIfReady(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        if (active) stopSharing("预览已关闭，共享已停止"); return true;
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
    private boolean permitted() { return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED; }
    @SuppressWarnings("deprecation")
    private int displayDegrees() { return getWindowManager().getDefaultDisplay().getRotation()*90; }
    private int dp(float n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h)); }
    private LinearLayout column() { LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private TextView label(String s,int size,int color,boolean bold) {
        TextView v=new TextView(this);
        v.setText(s); v.setGravity(Gravity.CENTER_VERTICAL); v.setTextColor(color); v.setTextSize(size);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }
    private GradientDrawable round(int color,int radius,int line) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if (line!=0) d.setStroke(dp(1),line);
        return d;
    }
    private Drawable button(int color,int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x32ffffff),round(color,radius,0),null);
    }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show(); }
    private class Finder extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Finder() { super(MainActivity.this); }
        @Override protected void onDraw(Canvas c) {
            c.translate(getWidth()/2f,getHeight()/2f);
            c.scale(getWidth()/96f,getWidth()/96f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xff57737f);
            for (int i=0; i<4; i++) {
                c.drawLine(17,-29,25,-29,p); c.drawArc(21,-29,29,-21,270,90,false,p);
                c.drawLine(29,-25,29,-17,p); c.rotate(90);
            }
            p.setColor(AQUA); c.drawCircle(0,0,16,p);
            p.setStyle(Paint.Style.FILL); c.drawCircle(0,0,5,p);
        }
    }
}

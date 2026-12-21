package cn.filmflow.lab;

import android.app.Activity;
import static cn.filmflow.lab.Ink.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.media.projection.MediaProjectionConfig;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public final class MainActivity extends Activity {
    static final int IMPORT_DLL=43;
    final Handler main=new Handler(Looper.getMainLooper());
    SharedPreferences hud,ls;
    LinearLayout layout,stack;
    int captureHeight,page;
    String key="";
    TextView status,checkDot,diagnosis,cta,other;
    final TextView[] tags=new TextView[3];
    TextView[] engines;
    Switch vsync,asyncToggle;
    TextView[] sizeOptions;
    LinearLayout controls,presetCard;
    boolean wide;
    void updatePreset(){
        if(page!=0||sizeOptions==null)return;
        mark(sizeOptions,3);
        asyncToggle.setChecked(ls.getBoolean("async",true));
        vsync.setChecked(hud.getBoolean("vsync",true));
        key="";refresh();
    }
    LinearLayout column(int gap){
        ScrollView scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);
        params.leftMargin=dp(gap);
        controls.addView(scroll,params);
        LinearLayout content=box(false);
        content.setPadding(0,0,0,dp(16));
        scroll.addView(content,-1,-2);
        return content;
    }
    boolean foreground;
    final Runnable watch=new Runnable(){
        public void run(){
            if(!foreground)return;
            refresh();
            main.postDelayed(this,600);
        }
    };
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout box(boolean horizontal){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(horizontal?0:1);l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    <T extends View> T add(LinearLayout l,T v,int height,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,height<0?height:dp(height));
        p.topMargin=dp(gap);l.addView(v,p);return v;
    }
    void flex(LinearLayout l,View v,int margin){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.leftMargin=dp(margin);l.addView(v,p);
    }
    TextView label(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    void click(View v,Runnable f){
        v.setFocusable(true);v.setOnClickListener(a->f.run());
        android.util.TypedValue ripple=new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true);
        v.setForeground(getDrawable(ripple.resourceId));
    }
    TextView btn(String s,Runnable f){
        TextView t=label(s,15,accent,true);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(46));
        click(t,f);return t;
    }
    void info(String title,String message){
        new android.app.AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("知道了",null).show();
    }
    LinearLayout card(){
        LinearLayout c=add(stack,box(false),-2,12);
        c.setBackground(Ink.shape(CARD,dp(18),LINE));c.setPadding(dp(16),dp(8),dp(16),dp(10));return c;
    }
    void title(LinearLayout c,String s,String help){
        LinearLayout row=add(c,box(true),-2,0);
        View rule=new View(this);
        rule.setBackground(Ink.shape(accent,dp(2),0));
        row.addView(rule,dp(3),dp(16));
        TextView t=label(s,17,TEXT,true);t.setPadding(dp(9),0,0,0);t.setMinHeight(dp(42));flex(row,t,0);
        if(help!=null){
            TextView i=btn("ⓘ",()->info(s,help));i.setContentDescription(s+"说明");i.setTextSize(19);
            row.addView(i,dp(44),dp(44));
        }
    }
    void divider(LinearLayout c){View v=add(c,new View(this),1,0);v.setBackgroundColor(0x26dec08d);}
    void link(LinearLayout c,String s,Runnable run){
        LinearLayout r=add(c,box(true),-2,0);r.setMinimumHeight(dp(50));
        flex(r,label(s,15,TEXT,false),0);r.addView(label("›",24,accent,false));click(r,run);
    }
    TextView[] segments(LinearLayout c,String... names){
        LinearLayout row=add(c,box(true),-2,3);row.setBackground(Ink.shape(BG,dp(12),LINE));
        row.setPadding(dp(4),dp(4),dp(4),dp(4));
        TextView[] a=new TextView[names.length];
        for(int i=0;i<a.length;i++){
            TextView t=a[i]=label(names[i],13,TEXT,true);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(41));
            t.setMaxLines(1);t.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            flex(row,t,0);
        }
        return a;
    }
    void mark(TextView[] a,int selected){
        for(int i=0;i<a.length;i++){
            boolean b=i==selected;a[i].setSelected(b);a[i].setTextColor(b?BG:MUTED);
            a[i].setBackground(Ink.shape(b?accent:0,dp(9),0));
        }
    }
    Switch toggle(LinearLayout c,String name,SharedPreferences prefs,String field){
        Switch s=add(c,new Switch(this),-2,0);
        s.setMinHeight(dp(50));s.setText(name);s.setTextColor(TEXT);s.setTextSize(15);
        s.setChecked(prefs.getBoolean(field,true));Ink.tint(s);
        s.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean(field,on).apply());return s;
    }
    final android.window.OnBackInvokedCallback backPage=()->show(0);
    void show(int index){
        if(page==0 && index!=0)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,backPage);
        if(page!=0 && index==0)getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backPage);
        page=index;key="";presetCard=null;layout.removeAllViews();
        if(layout.getParent() instanceof View){
            View parent=(View)layout.getParent();
            int available=parent.getWidth()-parent.getPaddingLeft()-parent.getPaddingRight();
            if(available>0)layout.getLayoutParams().width=Math.min(dp(wide&&page==0?1160:620),available);
        }
        LinearLayout bar=add(layout,box(true),62,0);
        if(page==0){
            ImageView seal=new ImageView(this);
            seal.setImageResource(R.drawable.jade_bottle);seal.setRotation(-5);seal.setScaleType(ImageView.ScaleType.FIT_CENTER);
            bar.addView(seal,dp(34),dp(40));
            TextView brand=label("韩添帧",23,TEXT,true);brand.setLetterSpacing(.08f);flex(bar,brand,12);
            ImageButton gear=new ImageButton(this);gear.setImageResource(R.drawable.gear);
            gear.setColorFilter(accent);gear.setBackgroundColor(0);gear.setContentDescription("设置");click(gear,()->show(1));
            bar.addView(gear,dp(48),dp(48));
        }else{
            TextView back=btn("‹",()->show(0));back.setContentDescription("返回");back.setTextSize(30);
            bar.addView(back,dp(44),dp(48));
            flex(bar,label(new String[]{"","设置","高级与诊断","关于"}[page],20,TEXT,true),4);
        }
        controls=box(true);
        layout.addView(controls,new LinearLayout.LayoutParams(-1,0,1));
        stack=column(0);
        if(page==0)home();else if(page==1)settings();else if(page==2)advanced();else about();
        refresh();
    }
    void home(){
        LinearLayout state=add(stack,box(false),-2,3);
        state.setBackground(new Ink.Landscape(dp(18)));
        state.setPadding(dp(18),dp(20),dp(14),dp(20));
        status=add(state,label("",19,TEXT,true),-2,0);
        LinearLayout chips=add(state,box(true),-2,12);
        for(int i=0;i<3;i++){
            TextView chip=tags[i]=label("",13,accent,false);
            chip.setGravity(Gravity.CENTER);chip.setMinHeight(dp(30));
            chip.setSingleLine();chip.setHorizontallyScrolling(false);
            chip.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            chip.setBackground(Ink.shape(0xe51c1b19,dp(8),shade(100)));
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,i==1?.72f:1.08f);
            if(i>0)cell.leftMargin=dp(7);
            chips.addView(chip,cell);
        }
        LinearLayout c=card();
        title(c,"引擎","独立算法无需导入文件。LSFG 需要从 Steam 安装目录选择正版 Lossless.dll，仅在本机读取。4.0 固定双倍，自检失败时尝试 3.1。切换引擎或导入文件会结束共享。");
        engines=segments(c,"独立算法","LSFG 3.1","LSFG 4.0");
        for(int i=0;i<3;i++){
            int id=i;
            click(engines[i],()->{
                if(id!=0&&!LsfgSettings.ready(this)){pickDll();return;}
                if(engines[id].isSelected())return;
                stopService(new Intent(this,ProjectionService.class));
                LsfgSettings.select(this,id!=0,id==2);refresh();
            });
        }
        engineHint=add(c,label("",13,MUTED,false),-2,12);
        LinearLayout file=add(c,box(true),-2,2);
        checkDot=label("",13,JADE,false);flex(file,checkDot,0);
        chooseDll=btn("",this::pickDll);file.addView(chooseDll);
        if(wide)stack=column(18);
        Presets.home(this);
        c=card();
        title(c,"采集与同步","原尺寸跟随共享窗口，最大约 830 万像素。高分屏建议先试 50% 运动分辨率。异步缓冲为 80 至 120 毫秒。采集设置在下次共享生效，同步设置在下次启动插帧时读取。");
        int[] heights={720,900,1080,CaptureSize.NATIVE};
        TextView[] opts=sizeOptions=segments(c,"720p","900p","1080p","原尺寸");
        for(int i=0;i<opts.length;i++){
            int j=i;if(heights[i]==captureHeight)mark(opts,i);
            click(opts[i],()->{
                captureHeight=heights[j];getPreferences(0).edit().putInt("height",captureHeight).apply();
                mark(opts,j);refresh();
                if(ProjectionService.sharing!=0)say("下次共享时生效");
            });
        }
        asyncToggle=toggle(c,"异步插帧",ls,"async");divider(c);
        vsync=toggle(c,"垂直同步",hud,"vsync");
        TextView hint=add(c,label("ⓘ  授权请选择「单个应用」",13,0xffc0beac,false),-2,2);
        hint.setPadding(dp(12),dp(11),dp(10),dp(11));hint.setBackground(Ink.shape(0xff282a26,dp(9),0));
        click(hint,()->info("共享授权","授权时选择单个应用，再选择哔哩哔哩或本地播放器。共享整个屏幕可能回录悬浮窗并黑屏。若系统只提供整屏选项，请取消。\n\n长按小窗启停，单击打开设置，拖动移位。要暂停或拖进度，先长按关闭插帧。"));
        c=card();link(c,"高级与诊断",()->show(2));divider(c);link(c,"关于",()->show(3));
        LinearLayout foot=add(layout,box(true),-2,0);foot.setPadding(0,dp(10),0,dp(14));
        cta=btn("",()->{
            if(ProjectionService.sharing==0)startShare();
            else stopService(new Intent(this,ProjectionService.class));
        });
        cta.setMinHeight(dp(54));cta.setTextSize(17);flex(foot,cta,0);
        other=btn("更换播放器",this::startShare);foot.addView(other,dp(112),dp(52));
    }
    TextView chooseDll,engineHint;
    void refresh(){
        if(page==0)Presets.sync(this);
        if(page!=0&&page!=2)return;
        boolean busy=LsfgSettings.importing(),ready=LsfgSettings.ready(this);
        int e=LsfgSettings.four(this)?2:LsfgSettings.enabled(this)?1:0;
        String issue=LsfgSettings.status(this);
        int state=ProjectionService.sharing;
        boolean sharing=state!=0,permission=Settings.canDrawOverlays(this);
        int factor=e==0?hud.getInt("multiplier",2):LsfgSettings.multiplier(this);
        String result=ls.getString("last40","待启动自检");
        String next=state+"|"+ready+busy+permission+factor+"|"+e+captureHeight+issue+result+ProjectionService.liveSize+ProjectionService.liveEngine;
        if(next.equals(key))return;
        key=next;
        if(page==2){
            diagnosis.setText((ready?"3.1  ·  资源已验证":"3.1  ·  未导入")+"\n4.0  ·  "+(ready?result:"未导入")+(issue.isEmpty()?"":"\n"+issue));
            return;
        }
        mark(engines,e);
        for(TextView t:engines)t.setEnabled(!busy);
        status.setText("●  "+new String[]{"尚未共享","共享中 · 等待插帧","引擎准备中","正在插帧"}[state]);
        status.setTextColor(sharing?JADE:TEXT);
        String size=sharing?ProjectionService.liveSize:captureHeight==CaptureSize.NATIVE?"原尺寸":captureHeight+"p";
        String name=ProjectionService.liveEngine.isEmpty()?new String[]{"独立算法","LSFG 3.1","LSFG 4.0"}[e]:ProjectionService.liveEngine;
        tags[0].setText(name);
        tags[1].setText(factor==0?"自适应":factor+"×");
        tags[2].setText(size);
        engineHint.setText(new String[]{"无需导入文件，支持自适应帧率","可选双倍或三倍插帧","双倍插帧，适合低帧率影片"}[e]);
        boolean problem=!issue.isEmpty() || (e==2&&result.contains("失败"));
        checkDot.setText(busy?"◌  导入中":problem?"●  查看诊断":ready?"●  资源就绪":"○  未导入");
        checkDot.setTextColor(busy?accent:problem?RED:ready?JADE:MUTED);
        chooseDll.setText(ready?"更换 DLL  ›":"导入正版 DLL  ›");chooseDll.setEnabled(!busy);
        cta.setText(sharing?"停止共享":busy?"正在导入…":permission?"选择播放器":"允许显示悬浮窗");
        cta.setEnabled(sharing||!busy);cta.setTextColor(sharing?RED:BG);
        cta.setBackground(Ink.shape(sharing?0xff241a19:accent,dp(15),sharing?RED:0));
        other.setVisibility(sharing?View.VISIBLE:View.GONE);
    }
    void applyTheme(int color){
        hud.edit().putInt(THEME,color).apply();
        Ink.load(hud);
        show(1);
    }
    void customTheme(){
        EditText field=new EditText(this);
        field.setSingleLine();field.setHint("#RRGGBB");
        field.setText(String.format("#%06X",accent&0xffffff));
        field.selectAll();
        FrameLayout container=new FrameLayout(this);
        container.setPadding(dp(24),dp(12),dp(24),0);
        container.addView(field,-1,-2);
        android.app.AlertDialog d=new android.app.AlertDialog.Builder(this)
            .setTitle("自定义主题色").setView(container)
            .setNegativeButton("取消",null).setPositiveButton("应用",null).show();
        d.getButton(-1).setOnClickListener(v->{
            String hex=field.getText().toString().trim();
            if(!hex.matches("#?[a-fA-F0-9]{6}")){
                field.setError("请输入六位色值，如 #85CEB3");return;
            }
            int color=android.graphics.Color.parseColor(hex.startsWith("#")?hex:"#"+hex);
            if(android.graphics.Color.luminance(color)<.21f){
                field.setError("墨色背景下偏暗，请选更亮的颜色");return;
            }
            d.dismiss();applyTheme(color);
        });
    }
    void themeCard(){
        LinearLayout c=card();title(c,"主题色",null);
        LinearLayout sample=add(c,box(true),48,4);
        sample.setBackground(shape(BG,dp(12),LINE));
        sample.setPadding(dp(12),0,dp(12),0);
        flex(sample,label("帧率预览",13,MUTED,false),0);
        sample.addView(label("25 → ",16,TEXT,true));
        sample.addView(label("50 FPS",16,accent,true));
        int[] colors={GOLD,JADE,0xff8fcaff,0xffc7afff,0xffffa1a8,0xfff7f7f7};
        String[] names={"鎏金","青玉","天青","藤紫","桃红","月白"};
        LinearLayout row=add(c,box(true),56,4);
        for(int i=0;i<colors.length;i++){
            int color=colors[i];
            TextView chip=label(color==accent?"✓":"",18,BG,true);
            chip.setContentDescription(names[i]);chip.setSelected(color==accent);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(shape(color,dp(16),0));
            FrameLayout cell=new FrameLayout(this);
            cell.addView(chip,new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
            cell.setContentDescription(names[i]);cell.setSelected(color==accent);
            click(cell,()->applyTheme(color));
            row.addView(cell,new LinearLayout.LayoutParams(0,-1,1));
        }
        link(c,String.format("自定义颜色   #%06X",accent&0xffffff),this::customTheme);
    }
    void settings(){
        themeCard();
        LinearLayout c=card();
        title(c,"插帧偏好",null);
        link(c,"悬浮窗权限",this::permission);
        link(c,"使用说明",this::guide);
        link(c,"高级与诊断",()->show(2));
    }
    void advanced(){
        Presets.advanced(this);
        LinearLayout c=card();
        title(c,"设备与版本",null);
        add(c,label(Build.MANUFACTURER+"  "+Build.MODEL+"\n"+Build.SOC_MODEL+"  ·  Android "+Build.VERSION.RELEASE+"\n韩添帧  0.20.0",15,TEXT,false),-2,6).setLineSpacing(dp(6),1);
        c=card();title(c,"引擎校验",null);
        diagnosis=add(c,label("",14,TEXT,false),-2,5);diagnosis.setLineSpacing(dp(6),1);
        c=card();title(c,"本机日志","日志记录时间、系统、芯片、亮度、性能和错误信息。不保存画面、音频、标题或网址。本机保留最近约 2 MiB，不自动上传。");
        link(c,"导出诊断日志",()->{
            String name="韩添帧-"+java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+".txt";
            try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,name),42);}
            catch(ActivityNotFoundException e){say("找不到系统文件选择器");}
        });
        divider(c);
        link(c,"清空本机日志",()->new android.app.AlertDialog.Builder(this)
            .setMessage("清空本机诊断记录？已导出的文件会保留。").setNegativeButton("取消",null)
            .setPositiveButton("清空",(d,i)->SessionLog.clear(()->say("日志清理完成"))).show());
    }
    void guide(){
        info("使用说明","本工具仅用于观影插帧，不适合游戏插帧。基于骁龙 8 Elite 处理器开发，不保证其他处理器的使用效果。\n\n请选择单个播放器，全屏播放后长按小窗启停。单击打开设置，拖动可移位。播放受保护内容时可能无法采集。\n\n关闭性能监控后，空闲 5 秒后贴边显示输出帧率。轻点或拖动恢复完整显示。\n\n三指轻触视频或侧滑返回可关闭插帧。也可点系统通知停止共享。");
    }
    void social(LinearLayout row,String name,String url){
        TextView t=btn(name,()->{
            if(url==null){
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("微信公众号","上行八度"));
                say("已复制“上行八度”，请在微信搜索公众号");
            }else try{
                startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));
            }catch(ActivityNotFoundException|SecurityException e){say("未找到可打开链接的应用");}
        });
        t.setContentDescription(url==null?"复制微信公众号名称":"打开"+name+"主页");
        t.setTextColor(url==null?JADE:accent);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(9,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        t.setBackground(Ink.shape(0xff292724,dp(10),LINE));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,name.length()>3?1.25f:1);
        if(row.getChildCount()>0)lp.leftMargin=dp(6);
        row.addView(t,lp);
    }
    void about(){
        ImageView logo=add(stack,new ImageView(this),110,32);
        logo.setImageResource(R.drawable.portrait);logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams imageParams=new LinearLayout.LayoutParams(dp(110),dp(110));
        imageParams.gravity=Gravity.CENTER_HORIZONTAL;imageParams.topMargin=dp(32);
        logo.setLayoutParams(imageParams);
        logo.setBackground(Ink.shape(0xffffffff,dp(25),0));logo.setClipToOutline(true);
        add(stack,label("韩添帧",25,accent,true),-2,18).setGravity(Gravity.CENTER);
        add(stack,label("为看《凡人修仙传》而做的安卓视频插帧工具",14,MUTED,false),-2,12).setGravity(Gravity.CENTER);
        LinearLayout c=card();
        LinearLayout author=add(c,box(true),44,0);
        flex(author,label("作者",15,MUTED,false),0);
        author.addView(label("上行八度",18,accent,true));
        LinearLayout row=add(c,box(true),-2,7);
        social(row,"哔哩哔哩","https://b23.tv/IH1x3Oa");
        social(row,"抖音","https://v.douyin.com/hoyukp5y4kw/");
        social(row,"小红书","https://xhslink.cn/o/Ac6V0LesdNh");
        social(row,"微信公众",null);
        add(c,label("点击微信公众复制公众号名称",12,MUTED,false),-2,10);
        c=card();
        link(c,"使用说明",this::guide);
        divider(c);
        link(c,"GitHub 项目主页",()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/SuperPZC/HanTianZhen")));}
            catch(ActivityNotFoundException|SecurityException ex){say("未找到可打开链接的应用");}
        });
        divider(c);
        link(c,"开源协议与第三方许可",()->{
            try(java.io.InputStream in=getAssets().open("LICENSES_ZH.txt")){
                info("开源协议与第三方许可",new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            }catch(Exception ex){say("无法读取许可");}
        });
    }
    void permission(){
        try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}
        catch(ActivityNotFoundException e){say("请在系统设置中允许显示悬浮窗");}
    }
    void startShare(){
        if(!Settings.canDrawOverlays(this)){permission();return;}
        stopService(new Intent(this,ProjectionService.class));
        startActivityForResult(getSystemService(MediaProjectionManager.class)
            .createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice()),41);
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);SessionLog.init(getFilesDir());
        hud=getSharedPreferences("floating_hud",0);ls=getSharedPreferences("lsfg",0);
        Ink.load(hud);
        if(!hud.getBoolean("v3Defaults",false))hud.edit().putBoolean("v3Defaults",true)
            .putInt("multiplier",2).putInt("lastFixed",2).putInt("fps",0).putBoolean("vsync",true).apply();
        boolean elite=Build.SOC_MODEL.toUpperCase(java.util.Locale.ROOT).contains("SM8750");
        captureHeight=getPreferences(0).getInt("height",getPreferences(0).getBoolean("hd",elite)?1080:720);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(BG);
        layout=box(false);layout.setGravity(Gravity.TOP);layout.setPadding(dp(18),0,dp(18),0);
        root.addView(layout,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER_HORIZONTAL));
        root.setOnApplyWindowInsetsListener((v,w)->{
            android.graphics.Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(i.left,i.top,i.right,i.bottom);return w;
        });
        root.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->{
            int available=r-l-v.getPaddingLeft()-v.getPaddingRight();
            float d=getResources().getDisplayMetrics().density;
            boolean next=HomeLayout.wide((int)(available/d),(int)((bt-t)/d),getResources().getConfiguration().smallestScreenWidthDp);
            if(next!=wide){wide=next;if(page==0)show(0);}
            int width=Math.min(dp(wide&&page==0?1160:620),available);
            ViewGroup.LayoutParams lp=layout.getLayoutParams();
            if(width>0&&lp.width!=width){lp.width=width;layout.setLayoutParams(lp);}
        });
        setContentView(root);show(b==null?0:b.getInt("page"));
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("page",page);}
    @Override public void onBackPressed(){if(page!=0)show(0);else super.onBackPressed();}
    @Override public void onResume(){
        super.onResume();foreground=true;Presets.resume(this);
        if(page==0)vsync.setChecked(hud.getBoolean("vsync",true));
        main.removeCallbacks(watch);watch.run();
    }
    @Override protected void onPause(){foreground=false;main.removeCallbacks(watch);super.onPause();}
    void pickDll(){
        if(LsfgSettings.importing())return;
        stopService(new Intent(this,ProjectionService.class));
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_LOCAL_ONLY,true),IMPORT_DLL);
        }catch(ActivityNotFoundException e){say("找不到系统文件选择器");}
    }
    void say(String message){runOnUiThread(()->Toast.makeText(getApplicationContext(),message,Toast.LENGTH_LONG).show());}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==IMPORT_DLL && result==RESULT_OK && data!=null && data.getData()!=null){
            Uri source=data.getData();
            if(!ContentResolver.SCHEME_CONTENT.equals(source.getScheme())){
                say("请从系统文件选择器选择 Lossless.dll");return;
            }
            stopService(new Intent(this,ProjectionService.class));
            LsfgSettings.importFile(this,source);
            refresh();
        }
        if(request==41 && result==RESULT_OK && data!=null&&!LsfgSettings.importing())
            startForegroundService(new Intent(this,ProjectionService.class).putExtra("grant",data)
                .putExtra("height",captureHeight));
        if(request==42 && result==RESULT_OK && data!=null && data.getData()!=null){
            Uri file=data.getData();
            new Thread(()->{
                try{SessionLog.exportTo(getContentResolver().openOutputStream(file,"wt"),
                    ok->say(ok?"诊断日志已保存":"导出失败，请换一个保存位置"));}
                catch(Exception ex){say("无法写入文件，请换一个保存位置");}
            },"CreateLog").start();
        }
    }
}

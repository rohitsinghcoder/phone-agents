package dev.rohit.phoneagents;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.provider.Settings;
import android.net.Uri;
import java.lang.ref.WeakReference;
import java.util.*;
import org.json.JSONObject;

public class Main extends Activity {
    static final String[] ids={"agy","codex","claude"};
    static final String[] names={"Antigravity","Codex","Claude Code"};
    static final String[] apps={"com.google.android.apps.antigravity","com.openai.chatgpt","com.anthropic.claude"};
    static final String[] targets={"Antigravity","ChatGPT","Claude"};
    static final String perm="com.termux.permission.RUN_COMMAND";
    static final String home="/data/data/com.termux/files/home";
    static final int bg=0xff0b0b0d, card=0xff19191c, fg=0xfff6f6f8, muted=0xffa6a6b0,
        blue=0xff94b5ff, ink=0xff131316, soft=0xff29292e, amber=0xffffc382;
    LinearLayout page;
    JSONObject states=new JSONObject();
    String busy="", problem="", token="";
    int next=-1;
    boolean wake,visible,loaded;
    Handler handler=new Handler(Looper.getMainLooper());
    int dp(int points){return Math.round(points*getResources().getDisplayMetrics().density);}
    GradientDrawable shape(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    LinearLayout box(boolean column){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(column?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        if(!column)l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    void add(LinearLayout p,View v,int w,int h,float weight,int left,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w>0?dp(w):w,h>0?dp(h):h,weight);
        lp.setMargins(dp(left),dp(top),0,0);p.addView(v,lp);
    }
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setIncludeFontPadding(false);return t;
    }
    TextView button(String s,int color,int fill,Runnable action){
        TextView t=text(s,15,color,true); t.setGravity(Gravity.CENTER);
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),shape(fill,13),null));
        t.setPadding(dp(8),0,dp(8),0); t.setOnClickListener(v->action.run());
        t.setFocusable(true);t.setMinimumHeight(dp(46));return t;
    }
    void note(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    Drawable logo(int i){
        try{return getPackageManager().getApplicationIcon(apps[i]);}
        catch(Exception e){return getApplicationInfo().loadIcon(getPackageManager());}
    }
    ShortcutInfo shortcut(int i){
        Bitmap bmp=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888);
        Drawable d=logo(i); d.setBounds(0,0,192,192);Canvas canvas=new Canvas(bmp);d.draw(canvas);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(bg);canvas.drawCircle(150,150,40,paint);
        paint.setColor(0xff385ff2);canvas.drawCircle(150,150,35,paint);
        Drawable badge=getDrawable(getResources().getIdentifier("mark","drawable",getPackageName()));
        badge.setBounds(102,102,198,198);badge.draw(canvas);
        Intent launch=new Intent(this,Quick.class).setAction("start."+ids[i]);
        return new ShortcutInfo.Builder(this,ids[i]).setShortLabel(names[i])
            .setLongLabel("Start "+names[i]).setIcon(Icon.createWithBitmap(bmp))
            .setIntent(launch).build();
    }
    void pin(int i){
        ShortcutManager sm=getSystemService(ShortcutManager.class);
        if(!sm.isRequestPinShortcutSupported() || !sm.requestPinShortcut(shortcut(i),null))
            note("Long-press Phone Agents on your home screen and drag out the shortcut.");
    }
    boolean permitted(){return checkSelfPermission(perm)==PackageManager.PERMISSION_GRANTED;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(bg);scroll.setFillViewport(true);
        page=box(true);scroll.addView(page);setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v,in)->{
            page.setPadding(dp(20)+in.getSystemWindowInsetLeft(),dp(22)+in.getSystemWindowInsetTop(),
                dp(20)+in.getSystemWindowInsetRight(),dp(30)+in.getSystemWindowInsetBottom());return in;});
        if(this instanceof Quick){
            for(int i=0;i<3;i++)if(("start."+ids[i]).equals(getIntent().getAction()))next=i;
        } else {
            ShortcutManager sm=getSystemService(ShortcutManager.class);
            if(!sm.isRateLimitingActive() && (sm.getDynamicShortcuts().size()!=3 || !getPreferences(0).contains("v2"))){
                sm.setDynamicShortcuts(Arrays.asList(shortcut(0),shortcut(1),shortcut(2)));getPreferences(0).edit().putBoolean("v2",true).apply();}
        }
        draw();
    }
    @Override public void onResume(){
        super.onResume();visible=true;
        if(permitted() && busy.isEmpty()){
            if(next>=0)send("start",ids[next]);else send("status","all");
        }else draw();
    }
    @Override public void onPause(){visible=false;super.onPause();}
    @Override public void onDestroy(){Reply.pending.remove(token);handler.removeCallbacksAndMessages(null);super.onDestroy();}
    void open(int i){
        Intent intent=getPackageManager().getLaunchIntentForPackage(apps[i]);
        if(intent==null){note("Install "+targets[i]+" to continue.");return;}
        startActivity(intent);
        if(this instanceof Quick)finish();
    }
    boolean live(String s){return s.startsWith("host ")||Arrays.asList("running","connected","connecting","pair","prompt","errored","disabled","unverified").contains(s);}
    void send(String op,String who){
        if(!busy.isEmpty()&&!busy.equals("status"))return;
        if(busy.equals("status")){Reply.pending.remove(token);busy="";}
        boolean interactive=op.equals("login")||op.equals("attach");
        String base="com.termux.RUN_COMMAND";
        Intent cmd=new Intent(base).setClassName("com.termux","com.termux.app.RunCommandService")
            .putExtra(base+"_PATH",home+"/PhoneAgents/agents.py")
            .putExtra(base+"_ARGUMENTS",new String[]{op,who})
            .putExtra(base+"_WORKDIR",home).putExtra(base+"_BACKGROUND",!interactive)
            .putExtra(base+"_SESSION_ACTION","0");
        if(!interactive){
            busy=op; problem=""; token=UUID.randomUUID().toString();
            String request=token;
            Reply.pending.put(token,new WeakReference<>(this));
            Intent callback=new Intent(this,Reply.class).setAction(token);
            cmd.putExtra(base+"_PENDING_INTENT",PendingIntent.getBroadcast(this,0,callback,
                PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_MUTABLE));
            handler.postDelayed(()->{if(Reply.pending.remove(request)!=null)receive("");},32000);
            draw();
        }
        try{
            if(startService(cmd)==null)throw new IllegalStateException();
        }catch(Exception e){
            Reply.pending.remove(token);busy="";next=-1;
            problem="Open Termux once and check the Run commands permission.";draw();
        }
    }
    void receive(String stdout){
        String op=busy;busy="";int i=next;next=-1;
        try{
            JSONObject result=new JSONObject(stdout);
            if(result.has("error")){problem=result.getString("error");draw();return;}
            states=result.getJSONObject("agents");wake=result.optBoolean("wake");loaded=true;draw();
            if(!visible)return;
            if(result.has("link")){
                Uri link=Uri.parse("https://chatgpt.com/codex/pair").buildUpon()
                    .appendQueryParameter("pairing_code",result.getString("link")).build();
                try{
                    startActivity(new Intent(Intent.ACTION_VIEW,link).setPackage(apps[1]));
                    if(this instanceof Quick)finish();
                }catch(ActivityNotFoundException e){send("pair","codex");}
                return;
            }
            if(result.has("pair")){pairDialog(result.getString("pair"));return;}
            if(i>=0 && op.equals("start")){
                String s=states.optString(ids[i]);
                if(s.equals("pair")){send("link","codex");return;}
                if(s.equals("login")){login();return;}
                if(s.equals("running")||s.startsWith("host ")||s.equals("connected")){
                    if(s.startsWith("host ")) note("Select "+s.substring(5)+" for this phone");
                    open(i);
                }else if(s.equals("errored")||s.equals("disabled")||s.equals("unverified")) note("Check your connection. Stop and start Codex to retry.");
                else if(s.equals("connecting"))note("Still connecting. Refresh in a few seconds.");
            }
        }catch(Exception e){
            problem="No reply from Termux. Open Termux once, then tap Refresh.";draw();
        }
    }
    TextView icon(TextView view,String name,int color,int size){
        view.setCompoundDrawables(new Symbol(name,color,dp(size)),null,null,null);
        view.setCompoundDrawablePadding(dp(8));return view;
    }
    TextView centered(TextView v,String name,int color,int size){
        icon(v,name,color,size);v.setSingleLine(true);v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->{
            int content=(int)Math.ceil(v.getPaint().measureText(v.getText().toString()))+dp(size+12);
            int padding=Math.max(dp(5),(r-l-content)/2);
            if(v.getPaddingLeft()!=padding)v.setPadding(padding,0,padding,0);
        });
        return v;
    }
    TextView tool(String action,String label,int color,int fill,Runnable click){
        TextView v=button("",color,fill,click);v.setContentDescription(label);
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),shape(fill,24),null));
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12),0,dp(12),0);
        v.setCompoundDrawables(new Symbol(action,color,dp(22)),null,null,null);
        return v;
    }
    LinearLayout sheet(String title,String message){
        LinearLayout sheet=box(true);
        sheet.setPadding(dp(22),dp(12),dp(22),dp(28));
        sheet.setBackground(shape(card,25));
        View handle=new View(this);handle.setBackground(shape(0xff505057,3));
        add(sheet,handle,36,4,0,0,0);((LinearLayout.LayoutParams)handle.getLayoutParams()).gravity=Gravity.CENTER;
        add(sheet,text(title,23,fg,true),-1,-2,0,0,21);
        if(message!=null)add(sheet,text(message,15,muted,false),-1,-2,0,0,10);
        return sheet;
    }
    Dialog show(LinearLayout sheet,boolean secure){
        Dialog d=new Dialog(this);d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(sheet);Window w=d.getWindow();w.setGravity(Gravity.BOTTOM);
        if(secure)w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setDimAmount(.58f);
        w.setLayout(-1,-2);d.setCanceledOnTouchOutside(true);d.show();return d;
    }
    void option(LinearLayout panel,Dialog d,String title,Runnable work){
        TextView v=button(title,fg,soft,()->{d.dismiss();work.run();});
        add(panel,v,-1,52,0,0,12);
    }
    void login(){
        LinearLayout p=sheet("Sign in to Claude Code","Finish signing in once in Termux. Then use your Claude Code shortcut.");
        Dialog d=show(p,false);option(p,d,"Sign in via Termux",()->send("login","claude"));
    }
    void pairDialog(String code){
        LinearLayout p=sheet("Pair with ChatGPT","In ChatGPT, choose Remote → Pair manually. Enter this temporary code.");
        TextView v=text(code,32,fg,true);v.setLetterSpacing(.1f);v.setGravity(Gravity.CENTER);
        add(p,v,-1,72,0,0,14);Dialog d=show(p,true);
        option(p,d,"Open ChatGPT",()->open(1));
    }
    void stop(int i){
        LinearLayout p=sheet(i<0?"Stop all agents?":"Stop "+names[i]+"?",
            "This interrupts any work in progress in "+(i<0?"these sessions.":"this session."));
        Dialog d=show(p,false);
        add(p,button(i<0?"Stop all":"Stop session",0xffffb5af,0xff42272a,()->{
            d.dismiss();send("stop",i<0?"all":ids[i]);}),-1,52,0,0,22);
        option(p,d,"Cancel",()->{});
    }
    void more(int i, boolean active){
        LinearLayout p=sheet(names[i],null);Dialog d=show(p,false);
        option(p,d,"Add to home screen",()->pin(i));
        if(active)option(p,d,"View in Termux",()->send("attach",ids[i]));
        if(i==1){
            option(p,d,"Pair directly with ChatGPT",()->send("link","codex"));
            option(p,d,"Show manual code",()->send("pair","codex"));
        }
        if(i==2)option(p,d,"Sign in to Claude Code",this::login);
        option(p,d,"Open "+targets[i]+" only",()->open(i));
    }
    void shortcuts(){
        LinearLayout p=sheet("Home screen shortcuts","Each shortcut starts or reuses its Termux session and opens the matching app.");
        Dialog d=show(p,false);
        for(int i=0;i<3;i++){
            final int n=i;
            TextView row=button(names[i],fg,soft,()->{d.dismiss();pin(n);});
            Drawable logo=logo(i);logo.setBounds(0,0,dp(32),dp(32));
            row.setCompoundDrawables(logo,null,new Symbol("pin",blue,dp(22)),null);
            row.setPadding(dp(14),0,dp(16),0);row.setCompoundDrawablePadding(dp(13));row.setGravity(Gravity.CENTER_VERTICAL);
            add(p,row,-1,60,0,0,12);
        }
    }
    void agent(int i){
        String s=states.optString(ids[i],"off");
        boolean active=live(s);
        LinearLayout panel=box(true);
        GradientDrawable frame=shape(card,22);frame.setStroke(dp(1),0xff26262b);panel.setBackground(frame);
        panel.setPadding(dp(17),dp(17),dp(17),dp(16));add(page,panel,-1,-2,0,0,13);
        LinearLayout row=box(false);add(panel,row,-1,-2,0,0,0);
        ImageView appIcon=new ImageView(this);appIcon.setImageDrawable(logo(i));add(row,appIcon,48,48,0,0,0);
        LinearLayout label=box(true);add(row,label,0,-2,1,13,0);
        TextView name=text(names[i],19,fg,true);name.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));add(label,name,-1,-2,0,0,0);
        String sub="Stopped";int shade=0xff777783;
        if(!loaded)sub="Checking…";
        else if(s.startsWith("host ")){sub=s.substring(5);shade=blue;}
        else if(s.equals("connected")){sub="Paired · localhost";shade=blue;}
        else if(s.equals("running")){sub="Running in Termux";shade=blue;}
        else if(s.equals("connecting"))sub="Connecting…";
        else if(s.equals("pair")){sub="Ready to pair";shade=amber;}
        else if(s.equals("login")){sub="Sign in required";shade=amber;}
        else if(s.equals("prompt")){sub="Check Termux";shade=amber;}
        else if(s.equals("unverified")){sub="Pairing unverified";shade=amber;}
        else if(!s.equals("off")){sub="Session "+s;shade=amber;}
        TextView state=icon(text(sub,13,muted,false),"dot",shade,10);
        state.setCompoundDrawablePadding(dp(5));add(label,state,-1,-2,0,0,5);
        add(row,tool("more",names[i]+" options",muted,card,()->more(i,active)),46,46,0,0,0);
        LinearLayout buttons=box(false);add(panel,buttons,-1,-2,0,0,17);
        String title=active?"Open "+targets[i]:"Start "+names[i];
        if(s.equals("login"))title="Sign in";
        if(s.equals("errored")||s.equals("disabled")||s.equals("unverified"))title="Check session";
        if(s.equals("pair"))title="Pair with ChatGPT";
        if(s.equals("prompt"))title="Check Termux";
        if(i==next)title="Starting…";
        if(i==1 && (busy.equals("link")||busy.equals("pair")))title="Pairing…";
        boolean ready=active && !s.equals("pair");
        int color=ready?ink:fg,fill=ready?0xffeeeef2:soft;
        TextView primary=button(title,color,fill,()->{
            if(!busy.isEmpty()&&!busy.equals("status"))return;
            if(s.equals("pair"))send("link","codex");
            else if(s.equals("errored")||s.equals("disabled")||s.equals("unverified"))send("status","all");
            else if(s.equals("login"))login();
            else if(s.equals("prompt"))send("attach",ids[i]);
            else {next=i;send("start",ids[i]);}
        });
        add(buttons,centered(primary,active||s.equals("login")?"open":"start",color,17),0,48,1,0,0);
        if(active)add(buttons,centered(button("Stop",fg,soft,()->stop(i)),"stop",muted,16),92,48,0,11,0);
    }
    void draw(){
        page.removeAllViews();
        LinearLayout top=box(false);add(page,top,-1,-2,0,0,0);
        ImageView badge=new ImageView(this);badge.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        add(top,badge,39,39,0,0,0);
        TextView title=text("Phone Agents",28,fg,true);title.setTypeface(Typeface.create(Typeface.DEFAULT,650,false));title.setLetterSpacing(-.025f);
        add(top,title,0,-2,1,12,0);
        if(permitted())add(top,tool("refresh","Refresh",fg,card,()->send("status","all")),46,46,0,0,0);
        if(!permitted()){
            add(page,text("Allow Phone Agents to run commands in Termux to start and stop your local sessions.",17,muted,false),-1,-2,0,0,26);
            add(page,button("Allow Termux access",ink,fg,()->requestPermissions(new String[]{perm},1)),-1,52,0,0,24);
            add(page,button("App settings",fg,soft,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))),-1,50,0,0,12);
            return;
        }
        int count=0;for(String id:ids)if(live(states.optString(id)))count++;
        String summary="Termux  ·  "+count+" running";
        if(!loaded)summary="Checking sessions…";
        else if(busy.equals("status"))summary="Refreshing…";
        else if(!busy.isEmpty()&&!busy.equals("status"))summary=busy.equals("link")||busy.equals("pair")?"Preparing pairing…":busy.equals("stop")?"Stopping…":"Starting…";
        LinearLayout header=box(false);add(page,header,-1,46,0,0,18);
        add(header,icon(text(summary,15,muted,true),"phone",muted,17),0,-2,1,2,0);
        if(count>0)add(header,button("Stop all",0xffffaaa6,bg,()->stop(-1)),76,46,0,0,0);
        if(!problem.isEmpty())add(page,text(problem,15,amber,false),-1,-2,0,0,10);
        for(int i=0;i<3;i++)agent(i);
        LinearLayout tools=box(false);tools.setPadding(dp(16),0,dp(16),0);
        tools.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),shape(card,18),null));
        tools.setOnClickListener(v->shortcuts());
        add(tools,icon(text("Home screen shortcuts",16,fg,true),"pin",blue,21),0,-2,1,0,0);
        TextView arrow=text("",14,muted,false);arrow.setCompoundDrawables(new Symbol("next",muted,dp(18)),null,null,null);
        add(tools,arrow,18,20,0,0,0);add(page,tools,-1,62,0,0,22);
        String foot=count==0?"Wake lock starts with your first session":wake?"Automatic wake lock · Releases when all stop":"Wake lock unavailable";
        TextView footer=text(foot,13,muted,false);footer.setGravity(Gravity.CENTER);add(page,footer,-1,-2,0,0,18);
    }
}

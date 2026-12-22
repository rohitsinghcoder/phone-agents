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
    LinearLayout page, navigation;
    TextView refreshButton, summary;
    final TextView[] tabs=new TextView[2];
    SharedPreferences prefs;
    long lastRefresh;
    boolean refreshAfterReturn, openingTermux;
    static final long FRESH_MS=30000;
    ScrollView scroll;
    final int[] scrollOffsets = new int[2];
    int renderedPage=-1, pendingTerminal=-1;
    JSONObject states=new JSONObject(), terminals=new JSONObject();
    boolean terminalPage,returnToTab;
    String busy="", problem="", token="", updated="";
    Runnable timeout;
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
        t.setFocusable(true);t.setMinimumHeight(dp(48));return t;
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
    ShortcutInfo returnShortcut(){
        return new ShortcutInfo.Builder(this,"favorite").setShortLabel("My terminal")
            .setIcon(Icon.createWithResource(this,getApplicationInfo().icon))
            .setIntent(new Intent(this,Quick.class).setAction("favorite")).build();
    }
    void pin(int i){pinShortcut(shortcut(i));}
    void pinShortcut(ShortcutInfo item){
        ShortcutManager sm=getSystemService(ShortcutManager.class);
        try{
            if(sm.isRequestPinShortcutSupported() && sm.requestPinShortcut(item,null))return;
        }catch(IllegalStateException ignored){}
            note("Long-press Phone Agents on your home screen and drag out the shortcut.");
    }
    static Insets safeArea(WindowInsets in){
        if(Build.VERSION.SDK_INT>=30){
            return in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
        }
        return in.getSystemWindowInsets();
    }
    boolean permitted(){return checkSelfPermission(perm)==PackageManager.PERMISSION_GRANTED;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("preferences",MODE_PRIVATE);
        LinearLayout root=box(true);root.setBackgroundColor(bg);
        topBar(root);
        navigation=box(true);add(root,navigation,-1,-2,0,0,0);
        tabBar();
        scroll=new ScrollView(this);scroll.setFillViewport(true);
        page=box(true);scroll.addView(page);add(root,scroll,-1,0,1,0,0);
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets safe=safeArea(in);
            root.setPadding(dp(18)+safe.left,dp(14)+safe.top,dp(18)+safe.right,safe.bottom);
            return in;
        });
        page.setPadding(0,0,0,dp(24));
        setContentView(root);
        if(state!=null)terminalPage=state.getBoolean("terminals");
        if(this instanceof Quick){
            if(state==null){
                terminalPage=returnToTab="favorite".equals(getIntent().getAction());
                for(int i=0;i<3;i++)if(("start."+ids[i]).equals(getIntent().getAction()))next=i;
            }
        } else {
            ShortcutManager sm=getSystemService(ShortcutManager.class);
            if(!sm.isRateLimitingActive() && (sm.getDynamicShortcuts().size()!=4 || !getPreferences(0).contains("v3"))){
                sm.setDynamicShortcuts(Arrays.asList(shortcut(0),shortcut(1),shortcut(2),returnShortcut()));getPreferences(0).edit().putBoolean("v3",true).apply();}
        }
        draw();
    }
    @Override public void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putBoolean("terminals",terminalPage);
    }
    @Override public void onResume(){
        super.onResume();visible=true;
        if(!permitted()){draw();return;}
        if(!busy.isEmpty())return;
        if(next>=0)send("start",ids[next]);
        else if(returnToTab)send("terminals","all");
        else if(!loaded || (prefs.getBoolean("auto",true) &&
                (refreshAfterReturn || SystemClock.elapsedRealtime()-lastRefresh>=FRESH_MS)))refresh();
        else draw();
    }
    @Override public void onPause(){
        visible=false;
        if(openingTermux)clearRequest();
        super.onPause();
    }
    @Override public void onDestroy(){Reply.pending.remove(token);handler.removeCallbacksAndMessages(null);super.onDestroy();}
    void open(int i){
        Intent intent=getPackageManager().getLaunchIntentForPackage(apps[i]);
        if(intent==null){note("Install "+targets[i]+" to continue.");return;}
        try{startActivity(intent);}
        catch(ActivityNotFoundException|SecurityException e){note("Could not open "+targets[i]+". Check the app in Android settings.");return;}
        if(this instanceof Quick)finish();
    }
    boolean live(String s){return s.startsWith("host ")||Arrays.asList("running","connected","connecting","pair","prompt","errored","disabled","unverified").contains(s);}
    boolean working(){return !busy.isEmpty()&&!busy.equals("overview");}
    void clearRequest(){
        Reply.pending.remove(token);
        if(timeout!=null)handler.removeCallbacks(timeout);
        timeout=null;busy="";next=-1;pendingTerminal=-1;openingTermux=false;
    }
    void fail(String message){
        problem=message;
        if(!visible)note(message);
        draw();
    }
    void send(String op,String who){
        if(working()){note("Please wait for the current action to finish.");return;}
        // An explicit action takes priority over a read-only refresh.
        if(busy.equals("overview")){
            if(op.equals("overview"))return;
            Reply.pending.remove(token);handler.removeCallbacks(timeout);timeout=null;busy="";
        }
        boolean interactive=Arrays.asList("login","attach","mux","newcli","resumecli").contains(op);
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
            timeout=()->{if(Reply.pending.remove(request)!=null)receive("");};
            handler.postDelayed(timeout,Arrays.asList("pair","link","start").contains(op)?90000:32000);
            draw();
        }else{
            refreshAfterReturn=true;openingTermux=true;busy=op;
            problem="";draw();
            timeout=()->{
                clearRequest();
                fail(TERMUX_BACKGROUND);
            };
            handler.postDelayed(timeout,3500);
        }
        try{
            if(startService(cmd)==null)throw new IllegalStateException();
        }catch(Exception e){
            clearRequest();
            fail("Open Termux once and check the Run commands permission.");
        }
    }
    void receive(String stdout){
        String op=busy;int i=next, requested=pendingTerminal;
        clearRequest();
        try{
            JSONObject result=new JSONObject(stdout);
            if(result.has("tabs")){
                // Retain only the list, never pairing credentials.
                terminals=new JSONObject().put("tabs",result.getJSONArray("tabs"))
                        .put("mux",result.getJSONArray("mux")).put("pin",result.optString("pin"));
            }else if(result.has("terminal_error")){
                terminals=new JSONObject();
                problem=result.getString("terminal_error");
            }
            if(result.has("error")){fail(result.getString("error"));return;}
            if(result.has("agents")){
                states=result.getJSONObject("agents");wake=result.optBoolean("wake");loaded=true;
                lastRefresh=SystemClock.elapsedRealtime();
                refreshAfterReturn=op.equals("pair")||op.equals("link");
                updated=android.text.format.DateFormat.getTimeFormat(this).format(new Date());
            }
            draw();
            if(!visible)return;
            if(op.equals("findtab") && requested>=0){openTerminal(requested);return;}
            if(returnToTab && result.has("tabs")){
                returnToTab=false;
                String key=result.optString("pin");
                if(key.isEmpty())fail("No favorite is available. Star a live tab below.");
                else jump(key);
                return;
            }
            if(op.equals("pin"))note(result.optString("pin").isEmpty()?"Favorite cleared":"Favorite saved");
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
                else if(s.equals("prompt"))fail("Open Antigravity in Termux to review the prompt.");
                else if(s.equals("missing"))fail("Install the Claude CLI in Termux, then refresh.");
                else if(s.equals("auth-unavailable"))fail("Could not check Claude sign-in. Try again in Termux.");
                else fail(names[i]+" did not start. Check its setup in Termux.");
            }
        }catch(Exception e){
            fail("No reply from Termux. Open Termux once, then tap Refresh.");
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
        v.setPadding(dp(13),0,dp(13),0);
        v.setCompoundDrawables(new Symbol(action,color,dp(22)),null,null,null);
        return v;
    }
    LinearLayout sheet(String title,String message){
        LinearLayout sheet=box(true);
        sheet.setPadding(dp(22),dp(12),dp(22),dp(28));
        sheet.setBackground(shape(card,25));
        LinearLayout heading=box(false);
        add(heading,text(title,23,fg,true),0,-2,1,0,0);
        add(sheet,heading,-1,-2,0,0,4);
        if(message!=null)add(sheet,text(message,15,muted,false),-1,-2,0,0,10);
        return sheet;
    }
    Dialog show(LinearLayout sheet,boolean secure){
        Dialog d=new Dialog(this);d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout heading=(LinearLayout)sheet.getChildAt(0);
        add(heading,tool("close","Close",muted,card,d::dismiss),48,48,0,6,0);
        ScrollView content=new ScrollView(this);
        content.addView(sheet);
        content.setOnApplyWindowInsetsListener((v,in)->{
            Insets safe=safeArea(in);
            sheet.setPadding(dp(22)+safe.left,dp(12),dp(22)+safe.right,dp(28)+safe.bottom);
            return in;
        });
        d.setContentView(content);Window w=d.getWindow();w.setGravity(Gravity.BOTTOM);
        if(secure)w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setDimAmount(.58f);
        w.setLayout(-1,-2);d.setCanceledOnTouchOutside(true);d.show();return d;
    }
    void option(LinearLayout panel,Dialog d,String title,Runnable work){
        TextView v=button(title,fg,soft,()->{d.dismiss();work.run();});
        add(panel,v,-1,52,0,0,12);
    }
    void toggle(LinearLayout sheet,String key,boolean defaultValue,String label,String hint){
        Switch toggle=new Switch(this);
        toggle.setText(label);toggle.setTextColor(fg);toggle.setTextSize(17);
        toggle.setMinHeight(dp(48));toggle.setSwitchPadding(dp(10));
        toggle.setChecked(prefs.getBoolean(key,defaultValue));
        toggle.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean(key,on).apply());
        add(sheet,toggle,-1,-2,0,0,12);
        add(sheet,text(hint,14,muted,false),-1,-2,0,0,0);
    }
    void settings(){
        LinearLayout p=sheet("Settings",null);
        toggle(p,"haptic",false,"Vibrate on tab switch","Feel a light tap when switching between Agents and Terminals.");
        toggle(p,"auto",true,"Refresh on return","Check again after 30 seconds or a session change. Turn off to refresh manually after the initial check.");
        add(p,text("Termux notifications",17,fg,true),-1,-2,0,0,26);
        add(p,text("Commands can make the Termux App notification buzz. Turn off vibration in Android for this channel to silence it across Termux.",14,muted,false),-1,-2,0,0,8);
        Dialog d=show(p,false);
        option(p,d,"Termux vibration settings",this::notificationSettings);
        option(p,d,"Done",()->{});
    }
    void notificationSettings(){
        Intent channel=new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE,"com.termux")
                .putExtra(Settings.EXTRA_CHANNEL_ID,"termux_notification_channel");
        Intent app=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE,"com.termux");
        for(Intent intent:new Intent[]{channel,app}){
            try{startActivity(intent);return;}
            catch(ActivityNotFoundException|SecurityException ignored){}
        }
        note("In Android Settings, open Termux notifications and choose Termux App.");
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
        if(i==1||active)option(p,d,"View terminals",()->selectPage(true));
        if(i==1){
            option(p,d,"Resume a saved chat in Termux",()->send("resumecli","codex"));
            option(p,d,"Pair directly with ChatGPT",()->send("link","codex"));
            option(p,d,"Show manual code",()->send("pair","codex"));
        }
        if(i==2)option(p,d,"Sign in to Claude Code",this::login);
        option(p,d,"Open "+targets[i]+" only",()->open(i));
    }
    void shortcuts(){
        LinearLayout p=sheet("Home screen shortcuts","Each shortcut starts or reuses its Termux session and opens the matching app.");
        Dialog d=show(p,false);
        option(p,d,"My favorite terminal",()->pinShortcut(returnShortcut()));
        for(int i=0;i<3;i++){
            final int n=i;
            TextView row=button(names[i],fg,soft,()->{d.dismiss();pin(n);});
            Drawable logo=logo(i);logo.setBounds(0,0,dp(32),dp(32));
            row.setCompoundDrawables(logo,null,new Symbol("pin",blue,dp(22)),null);
            row.setPadding(dp(14),0,dp(16),0);row.setCompoundDrawablePadding(dp(13));row.setGravity(Gravity.CENTER_VERTICAL);
            add(p,row,-1,60,0,0,12);
        }
    }
    void findTerminal(int i){
        if(working()){note("Please wait for the current action to finish.");return;}
        pendingTerminal=i;
        send("findtab",ids[i]);
    }
    void openTerminal(int i){
        org.json.JSONArray tabs=terminals.optJSONArray("tabs");
        org.json.JSONArray mux=terminals.optJSONArray("mux");
        if(tabs==null||mux==null){fail("Could not find terminals. Tap Refresh to retry.");return;}
        String label=i==1?"Codex CLI":names[i];
        String match="", favorite=terminals.optString("pin");
        for(int n=0;n<tabs.length();n++){
            JSONObject tab=tabs.optJSONObject(n);
            if(!label.equals(tab.optString("title")))continue;
            String key=tab.optString("key");
            if(match.isEmpty()||key.equals(favorite))match=key;
        }
        if(!match.isEmpty()){jump(match);return;}
        if(i==0){
            for(int n=0;n<mux.length();n++){
                JSONObject session=mux.optJSONObject(n);
                if(session.optString("server").equals("phone-agents") && label.equals(session.optString("title"))){
                    String tab=session.optString("tab");
                    if(tab.isEmpty())send("mux",session.optString("key"));else jump(tab);
                    return;
                }
            }
        }
        if(i==1){
            LinearLayout p=sheet("Codex in Termux","The remote host runs in the background. Open a saved chat or start a new one.");
            Dialog d=show(p,false);
            option(p,d,"Resume a saved chat",()->send("resumecli","codex"));
            option(p,d,"New Codex CLI",()->send("newcli","codex"));
        }else send("newcli",ids[i]);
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
        if(!loaded)sub=problem.isEmpty()?"Checking…":"Status unavailable";
        else if(s.startsWith("host ")){sub=s.substring(5);shade=blue;}
        else if(s.equals("connected")){sub="Paired · localhost";shade=blue;}
        else if(s.equals("running")){sub="Running in Termux";shade=blue;}
        else if(s.equals("connecting"))sub="Connecting…";
        else if(s.equals("pair")){sub="Ready to pair";shade=amber;}
        else if(s.equals("login")){sub="Sign in required";shade=amber;}
        else if(s.equals("missing")){sub="Claude CLI missing";shade=amber;}
        else if(s.equals("auth-unavailable")){sub="Sign-in check failed";shade=amber;}
        else if(s.equals("prompt")){sub="Check Termux";shade=amber;}
        else if(s.equals("unverified")){sub="Pairing unverified";shade=amber;}
        else if(!s.equals("off")){sub="Session "+s;shade=amber;}
        TextView state=icon(text(sub,13,muted,false),"dot",shade,10);
        state.setCompoundDrawablePadding(dp(5));add(label,state,-1,-2,0,0,5);
        add(row,tool("more",names[i]+" options",muted,card,()->more(i,active)),48,48,0,0,0);
        LinearLayout buttons=box(false);add(panel,buttons,-1,-2,0,0,17);
        boolean waiting=i==next;
        boolean ready=s.equals("connected")||s.equals("running")||s.startsWith("host ");
        String title=ready?targets[i]:"Start";
        if(s.equals("missing")||s.equals("auth-unavailable"))title="Retry";
        if(s.equals("login"))title="Sign in";
        boolean needsCheck=s.equals("errored")||s.equals("disabled")||s.equals("unverified")||s.equals("connecting");
        if(needsCheck)title="Refresh";
        if(s.equals("pair"))title="Pair";
        if(s.equals("prompt"))title="Review";
        if(waiting)title="Connecting…";
        if(i==1 && (busy.equals("link")||busy.equals("pair")))title="Pairing…";
        ready=ready&&!waiting;
        int color=ready?ink:fg,fill=ready?0xffeeeef2:soft;
        TextView primary=button(title,color,fill,()->{
            if(s.equals("pair"))send("link","codex");
            else if(needsCheck)refresh();
            else if(s.equals("login"))login();
            else if(s.equals("prompt"))findTerminal(i);
            else if(working())note("Please wait for the current action to finish.");
            else {next=i;send("start",ids[i]);}
        });
        if(waiting){primary.setEnabled(false);primary.setAlpha(.68f);}
        else centered(primary,needsCheck?"refresh":ready||s.equals("login")?"open":"start",color,17);
        primary.setContentDescription(title+" · "+names[i]);
        add(buttons,primary,0,48,1,0,0);
        TextView local=centered(button("Termux",fg,soft,()->findTerminal(i)),"terminal",muted,17);
        local.setContentDescription("Open "+names[i]+" in Termux");
        add(buttons,local,106,48,0,9,0);
        if(active)add(buttons,tool("stop","Stop "+names[i],muted,soft,()->stop(i)),48,48,0,9,0);
    }
    void refresh(){send("overview","all");}
    void selectPage(boolean terminals){
        if(terminalPage==terminals)return;
        terminalPage=terminals;
        if(prefs.getBoolean("haptic",false))navigation.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        draw();
    }
    static final String TERMUX_BACKGROUND="Termux did not come to the front. Open it to check the new tab.";
    void openTermux(){
        Intent launch=getPackageManager().getLaunchIntentForPackage("com.termux");
        if(launch==null){note("Install Termux first.");return;}
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try{startActivity(launch);}
        catch(ActivityNotFoundException|SecurityException e){note("Could not open Termux. Check the app in Android settings.");}
    }
    void jump(String key){
        if(key.isEmpty()){fail("Choose a live tab first.");return;}
        send("jump",key);
        if(busy.equals("jump")){
            openTermux();
            if(this instanceof Quick)finish();
        }
    }
    void topBar(LinearLayout root){
        LinearLayout top=box(false);add(root,top,-1,-2,0,0,0);
        ImageView badge=new ImageView(this);badge.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        add(top,badge,36,36,0,0,0);
        TextView title=text("Phone Agents",26,fg,true);
        title.setTypeface(Typeface.create(Typeface.DEFAULT,650,false));title.setLetterSpacing(-.025f);
        title.setAutoSizeTextTypeUniformWithConfiguration(16,26,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setMaxLines(1);title.setGravity(Gravity.CENTER_VERTICAL);
        add(top,title,0,48,1,10,0);
        refreshButton=tool("refresh","Refresh",fg,card,this::refresh);
        add(top,refreshButton,48,48,0,6,0);
        add(top,tool("settings","Settings",fg,card,this::settings),48,48,0,8,0);
    }
    void tabBar(){
        LinearLayout group=box(false);group.setPadding(dp(4),dp(4),dp(4),dp(4));group.setBackground(shape(card,16));
        add(navigation,group,-1,56,0,0,15);
        for(int i=0;i<2;i++){
            boolean terminals=i==1;
            tabs[i]=button(terminals?"Terminals":"Agents",fg,card,()->selectPage(terminals));
            add(group,tabs[i],0,48,1,0,0);
        }
        summary=text("",14,muted,false);
        summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        add(navigation,summary,-1,-2,0,3,10);
        summary.setMinHeight(dp(28));
    }
    void updateHeader(){
        boolean allowed=permitted();
        navigation.setVisibility(allowed?View.VISIBLE:View.GONE);
        refreshButton.setVisibility(allowed?View.VISIBLE:View.GONE);
        boolean idle=busy.isEmpty();
        refreshButton.setEnabled(idle);refreshButton.setAlpha(idle?1f:.45f);
        for(int i=0;i<2;i++){
            boolean selected=terminalPage==(i==1);
            if(renderedPage<0 || tabs[i].isSelected()!=selected){
                tabs[i].setSelected(selected);
                tabs[i].setTextColor(selected?fg:muted);
                tabs[i].setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),
                        shape(selected?0xff35353b:card,13),null));
            }
        }
        String message;
        switch(busy){
            case "overview":message=loaded?"Refreshing…":"Checking sessions…";break;
            case "terminals":case "findtab":message="Finding terminal…";break;
            case "link":case "pair":message="Preparing pairing…";break;
            case "pin":message="Saving favorite…";break;
            case "jump":message="Switching tab…";break;
            case "login":case "mux":case "attach":case "newcli":case "resumecli":
                message="Opening Termux…";break;
            case "stop":message="Stopping…";break;
            case "start":message="Starting "+(next<0?"agent":names[next])+"…";break;
            default:
                int count=0;
                for(String id:ids)if(live(states.optString(id)))count++;
                message=terminalPage?"Termux":loaded?count+" running":"Termux";
                if(!updated.isEmpty())message+="  ·  Checked "+updated;
        }
        summary.setText(message);
    }
    void terminalItem(JSONObject item,boolean mux){
        String key=item.optString("key"), title=item.optString("title");
        int number=item.optInt("number");
        String tab=mux?item.optString("tab"):key;
        String detail=mux?"Tap to attach":item.optString("folder");
        boolean pinned=!mux && key.equals(terminals.optString("pin"));
        LinearLayout row=box(false);row.setPadding(dp(14),dp(12),dp(10),dp(12));
        row.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),shape(card,17),null));
        TextView index=text(mux?">_":String.valueOf(number),16,mux?muted:blue,true);
        index.setBackground(shape(mux?soft:0xff202943,11));index.setGravity(Gravity.CENTER);
        index.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);add(row,index,38,38,0,0,0);
        LinearLayout info=box(true);add(row,info,0,-2,1,13,0);
        TextView name=text(title,17,fg,true);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(info,name,-1,-2,0,0,0);
        add(info,text(detail,13,muted,false),-1,-2,0,0,4);
        if(!mux){
            String description=(pinned?"Remove favorite":"Favorite")+" · Tab "+number+" · "+title;
            TextView fav=tool(pinned?"starred":"star",description,pinned?blue:muted,card,()->send("pin",pinned?"none":key));
            fav.setSelected(pinned);
            add(row,fav,48,48,0,0,0);
        }
        TextView arrow=text("",14,muted,false);arrow.setCompoundDrawables(new Symbol("next",muted,dp(18)),null,null,null);
        add(row,arrow,22,22,0,2,0);
        row.setFocusable(true);
        row.setContentDescription((mux?"Session ":"Tab "+number+" · ")+title+" · "+detail);
        row.setOnClickListener(v->{if(tab.isEmpty())send("mux",key);else jump(tab);});
        add(page,row,-1,-2,0,0,9);
    }
    void terminalList(){
        org.json.JSONArray tabs=terminals.optJSONArray("tabs"),mux=terminals.optJSONArray("mux");
        if(tabs==null||mux==null){
            if(problem.isEmpty() && busy.isEmpty())add(page,button("Load terminals",fg,soft,this::refresh),-1,48,0,0,18);
            return;
        }
        String pin=terminals.optString("pin");
        for(int i=0;i<tabs.length();i++){
            JSONObject tab=tabs.optJSONObject(i);
            if(pin.equals(tab.optString("key"))){
                String label="Return to tab "+tab.optInt("number")+"  ·  "+tab.optString("title");
                add(page,centered(button(label,ink,fg,()->jump(pin)),"open",ink,17),-1,52,0,0,10);
            }
        }
        add(page,text("Termux tabs  ·  "+tabs.length(),15,muted,true),-1,-2,0,4,22);
        for(int i=0;i<tabs.length();i++)terminalItem(tabs.optJSONObject(i),false);
        if(tabs.length()==0)add(page,text("No live tabs found.",15,fg,false),-1,-2,0,4,12);
        boolean detached=false;
        for(int i=0;i<mux.length();i++){
            JSONObject session=mux.optJSONObject(i);
            if(!session.optString("tab").isEmpty())continue;
            if(!detached)add(page,text("Detached tmux sessions",15,muted,true),-1,-2,0,4,24);
            detached=true;
            terminalItem(session,true);
        }
        add(page,text("Star a tab for quick access. If switching is unavailable, tap TABS in Termux and choose its number.",14,muted,false),-1,-2,0,4,18);
        add(page,button("Resume a saved Codex chat",fg,soft,()->send("resumecli","codex")),-1,48,0,0,18);
        add(page,button("New Codex CLI",fg,soft,()->send("newcli","codex")),-1,48,0,0,10);
    }
    void disableActions(View view){
        if(view.isClickable()){view.setEnabled(false);view.setAlpha(.55f);}
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)disableActions(group.getChildAt(i));
        }
    }
    void draw(){
        updateHeader();
        if(renderedPage>=0 && !page.isLayoutRequested())scrollOffsets[renderedPage]=scroll.getScrollY();
        renderedPage=terminalPage?1:0;
        if(!problem.isEmpty())scrollOffsets[renderedPage]=0;
        page.removeAllViews();
        render();
        if(working())disableActions(page);
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            public boolean onPreDraw(){
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                scroll.scrollTo(0,scrollOffsets[renderedPage]);
                return true;
            }
        });
    }
    void render(){
        if(!permitted()){
            add(page,text("Allow Phone Agents to run commands in Termux to start and stop your local sessions.",17,muted,false),-1,-2,0,0,26);
            add(page,button("Allow Termux access",ink,fg,()->requestPermissions(new String[]{perm},1)),-1,52,0,0,24);
            add(page,button("App settings",fg,soft,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))),-1,50,0,0,12);
            return;
        }
        if(!problem.isEmpty()){
            TextView warning=text(problem,15,amber,false);
            warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
            add(page,warning,-1,-2,0,3,10);
        }
        if(TERMUX_BACKGROUND.equals(problem))add(page,button("Open Termux",fg,soft,this::openTermux),-1,48,0,0,12);
        if(terminalPage){terminalList();return;}
        int count=0;for(String id:ids)if(live(states.optString(id)))count++;
        for(int i=0;i<3;i++)agent(i);
        LinearLayout tools=box(false);tools.setPadding(dp(16),0,dp(16),0);
        tools.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),shape(card,18),null));
        tools.setOnClickListener(v->shortcuts());
        add(tools,icon(text("Home screen shortcuts",16,fg,true),"pin",blue,21),0,-2,1,0,0);
        TextView arrow=text("",14,muted,false);arrow.setCompoundDrawables(new Symbol("next",muted,dp(18)),null,null,null);
        add(tools,arrow,18,20,0,0,0);add(page,tools,-1,62,0,0,22);
        if(count>0)add(page,button("Stop all agents",0xffffaaa6,bg,()->stop(-1)),-1,48,0,0,10);
        String foot=!loaded?"":count==0?"Wake lock starts with your first session":wake?"Automatic wake lock · Releases when all stop":"Wake lock unavailable";
        TextView footer=text(foot,13,muted,false);footer.setGravity(Gravity.CENTER);add(page,footer,-1,-2,0,0,18);
    }
}

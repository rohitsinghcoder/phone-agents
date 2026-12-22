package dev.rohit.phoneagents;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Line icons sharing a 24dp grid. */
final class Symbol extends Drawable {
    final String name;
    final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    Symbol(String name,int color,int size){
        this.name=name;pen.setColor(color);pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeJoin(Paint.Join.ROUND);pen.setStrokeWidth(1.85f);
        setBounds(0,0,size,size);
    }
    @Override public void draw(Canvas c){
        Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
        Path path=new Path();
        switch(name){
            case "close":
                c.drawLine(6,6,18,18,pen);c.drawLine(18,6,6,18,pen);break;
            case "settings":
                for(int y=6;y<=18;y+=6){
                    int x=y==12?15:9;
                    c.drawLine(3,y,x-2.5f,y,pen);c.drawLine(x+2.5f,y,21,y,pen);
                    c.drawCircle(x,y,2.4f,pen);
                }
                break;
            case "refresh":
                c.drawArc(4,4,20,20,-30,304,false,pen);
                path.moveTo(20,3);path.lineTo(20,9);path.lineTo(14,9);break;
            case "more":
                pen.setStyle(Paint.Style.FILL);
                for(int x=5;x<21;x+=7)c.drawCircle(x,12,1.65f,pen);break;
            case "terminal":
                path.moveTo(4,5);path.lineTo(11,12);path.lineTo(4,19);
                c.drawLine(13,19,21,19,pen);break;
            case "stop":
                pen.setStyle(Paint.Style.FILL);c.drawRoundRect(5,5,19,19,3,3,pen);break;
            case "open":
                path.moveTo(5,19);path.lineTo(18,6);path.moveTo(6,6);path.lineTo(18,6);path.lineTo(18,18);break;
            case "next": path.moveTo(9,5);path.lineTo(16,12);path.lineTo(9,19);break;
            case "pin":
                for(int x:new int[]{3,14})for(int y:new int[]{3,14})
                    if(x+y<28)c.drawRoundRect(x,y,x+7,y+7,1.8f,1.8f,pen);
                c.drawLine(14,17.5f,21,17.5f,pen);c.drawLine(17.5f,14,17.5f,21,pen);break;
            case "phone":
                c.drawRoundRect(5,2,19,22,3,3,pen);c.drawLine(10,18.5f,14,18.5f,pen);break;
            case "starred":
            case "star":
                if(name.equals("starred"))pen.setStyle(Paint.Style.FILL_AND_STROKE);
                for(int i=0;i<10;i++){
                    double angle=Math.PI*(i*.2-.5);float radius=i%2==0?9.6f:4.9f;
                    float x=12+radius*(float)Math.cos(angle),y=12+radius*(float)Math.sin(angle);
                    if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
                }
                path.close();break;
            case "dot":pen.setStyle(Paint.Style.FILL);c.drawCircle(12,12,8,pen);break;
            case "start":pen.setStyle(Paint.Style.FILL);path.moveTo(6,4);path.lineTo(20,12);path.lineTo(6,20);path.close();break;
        }
        c.drawPath(path,pen);c.restore();
    }
    public void setAlpha(int a){pen.setAlpha(a);}
    public void setColorFilter(ColorFilter f){pen.setColorFilter(f);}
    public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}

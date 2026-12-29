precision highp float;
uniform sampler2D X;
uniform vec2 R;      // 画面の大きさ
uniform vec3 F;      // 画像1あたりの画素数と、左上の位置
uniform vec2 V;      // 傾き
uniform float T;
uniform float W;     // 0 = 黒い背景、1 = 白い背景
const vec2 S=vec2(1000.,1312.);
float hash(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}
float noise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hash(i),hash(i+vec2(1.,0.)),f.x),mix(hash(i+vec2(0.,1.)),hash(i+vec2(1.,1.)),f.x),f.y);}
float fbm(vec2 p){return .55*noise(p)+.28*noise(p*2.1+7.)+.17*noise(p*4.3+3.);}
vec3 at(vec2 q){return texture2D(X,clamp(q/S,.001,.999)).rgb;}   // 明るさ・奥行き・輪郭
float dust(vec2 p,float cell,float r,float sp){
  p.y+=T*sp;p.x+=sin(T*.13+p.y*.004)*18.;vec2 c=floor(p/cell),f=fract(p/cell);float h=hash(c+cell);
  vec2 o=vec2(.2+.6*hash(c+3.1),.2+.6*hash(c+8.7));float d=length(f-o)*cell;
  return step(.62,h)*exp(-d*d/(r*r*(.4+h)))*(.45+.55*sin(T*(.4+h)+h*40.));}
void main(){
  vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
  vec2 q=(p-F.yz)/F.x;
  // 翼は肩を軸にわずかに羽ばたき、衣のすそは風を受けて揺れる
  float w=smoothstep(560.,1000.,q.x)*(1.-smoothstep(520.,760.,q.y));
  float a=w*(.017*sin(T*.55)+.006*sin(T*1.27+q.x*.006));
  vec2 c=vec2(575.,235.);vec2 e=q-c;q=c+vec2(e.x-a*e.y,e.y+a*e.x);
  float s=smoothstep(560.,1250.,q.y);
  q+=s*vec2(2.6*sin(q.y*.011-T*.8+q.x*.006)+1.3*sin(q.y*.027-T*1.3),1.2*sin(q.x*.017+T*.7));
  // 奥行きに合わせてずらす
  float h=.6;for(int i=0;i<5;i++)h=mix(h,at(q-V*(h-.55)*62.).g,.7);
  q-=V*(h-.55)*62.;
  vec3 t=at(q);float m=t.b;
  if(q.x>999.||q.y>1311.)m*=0.;
  // 面の向き：大きな丸みは奥行きから、細かなひだは明暗から
  vec2 g=vec2(at(q+vec2(7.,0.)).g-at(q-vec2(7.,0.)).g,at(q+vec2(0.,7.)).g-at(q-vec2(0.,7.)).g)*9.;
  vec2 k=vec2(at(q+vec2(1.6,0.)).r-at(q-vec2(1.6,0.)).r,at(q+vec2(0.,1.6)).r-at(q-vec2(0.,1.6)).r)*1.5;
  vec3 n=normalize(vec3(-g-k,1.));
  float o=T*.24;
  vec3 L=normalize(vec3(cos(o)*1.15+V.x*.8,-.42+.45*sin(o*.7)+V.y*.6,.62));
  vec2 spot=vec2(430.+430.*cos(o),560.+380.*sin(o*.7))+V*160.;
  float fall=exp(-pow(length((q-spot)*vec2(1.,.8))/470.,2.));
  float d=max(dot(n,L),0.),sp=pow(max(dot(n,normalize(L+vec3(0.,0.,1.))),0.),26.);
  float lum=pow(t.r,1.5)*1.12;
  float dk=lum*(.10+1.75*pow(d,1.6)*(.22+1.15*fall))+sp*fall*(.06+.40*t.r);
  float lt=pow(t.r,1.12)*(.50+.42*d+.16*fall);
  // 背景：像の後ろにまわる光と、流れる霧
  vec2 b=p/R.x;float mist=fbm(b*vec2(1.7,2.6)+vec2(T*.018,-T*.012)+fbm(b*3.+T*.02));
  vec2 bs=(p-F.yz)/F.x-(spot*vec2(.6,.9)+vec2(250.,0.));
  float halo=exp(-dot(bs,bs)/(620.*620.));
  float bk=.022+.17*halo*(.35+1.05*mist)+.030*mist*smoothstep(.35,1.,p.y/R.y);
  float bw=.905-.05*(1.-halo)*mist;
  float col=mix(mix(bk,dk,m),mix(bw,min(lt,1.),m),W);
  // 手前の霧と、光に浮かぶ細かな塵
  float fr=fbm(b*vec2(1.3,2.)+vec2(-T*.03,T*.008))*smoothstep(.62,1.05,p.y/R.y);
  col=mix(col,mix(.075,.90,W),fr*mix(.55,.35,W));
  float u=R.x/1080.;vec2 z=p/u;if(R.x>1500.)z=p/(u*.62);
  float du=dust(z+V*70.,150.,3.4,7.)+dust(z*1.0+V*130.+400.,260.,5.5,12.)*.8+dust(z+V*30.+90.,90.,1.7,4.)*.7;
  col+=du*mix(.42,-.16,W)*(.25+halo+.6*fall);
  col=mix(1.-exp(-max(col,0.)*1.5),clamp(col,0.,1.),W);
  col+=(hash(gl_FragCoord.xy+fract(T))-.5)/90.;
  gl_FragColor=vec4(vec3(col)*mix(vec3(.975,.99,1.02),vec3(1.),W),1.);
}

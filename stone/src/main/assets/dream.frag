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
float orb(vec2 p,float cell,float r,float sp){   // 立ちのぼる光の粒：芯とにじみ
  p.y+=T*sp;p.x+=sin(T*.35+p.y*.006)*26.;vec2 c=floor(p/cell),f=fract(p/cell);float h=hash(c+cell);
  vec2 o=vec2(.3+.4*hash(c+3.1),.3+.4*hash(c+8.7));float d=length(f-o)*cell,z=r*(.5+h);
  return step(.5,h)*(exp(-d*d/(z*z))+.16*exp(-d*d/(z*z*22.)))*(.5+.5*sin(T*(.6+h)+h*40.));}
void main(){
  vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
  vec2 q0=(p-F.yz)/F.x,q=q0;
  float w=smoothstep(560.,1000.,q.x)*(1.-smoothstep(520.,760.,q.y));
  float a=w*(.034*sin(T*.9)+.010*sin(T*2.0+q.x*.006));
  vec2 c=vec2(575.,235.);vec2 e=q-c;q=c+vec2(e.x-a*e.y,e.y+a*e.x);
  float s=smoothstep(560.,1250.,q.y);
  q+=s*vec2(5.0*sin(q.y*.011-T*1.3+q.x*.006)+2.0*sin(q.y*.027-T*2.1),2.0*sin(q.x*.017+T*1.2));
  float h=.6;for(int i=0;i<5;i++)h=mix(h,at(q-V*(h-.55)*74.).g,.7);
  q-=V*(h-.55)*74.;
  vec3 t=at(q);float m=t.b;
  if(q.x>999.||q.y>1311.)m*=0.;
  // 翼の先が、細かな塵になって風に流れる
  float br=.5+.5*sin(T*.5);
  float zone=smoothstep(600.,1000.,q.x)*(1.-smoothstep(560.,800.,q.y));
  float grain=.5*noise(q*.02+vec2(-T*.12,T*.08))+.3*noise(q*.09)+.2*noise(q*.55);
  float ct=zone*(.42+.34*br)-grain;
  m*=1.-smoothstep(-.10,.06,ct);
  float ash=0.;
  for(int i=0;i<4;i++){float ag=fract(T*.11+float(i)*.25),id=floor(T*.11+float(i)*.25)+float(i)*7.;
    vec2 y=q0-vec2(70.*ag+30.*sin(ag*5.+q0.y*.012),-230.*ag*ag-40.*ag);
    vec2 ce=floor((y+9.*vec2(noise(y*.05),noise(y*.05+40.)))/4.6);float hh=hash(ce+id);vec2 f=fract((y+9.*vec2(noise(y*.05),noise(y*.05+40.)))/4.6)-vec2(.3+.4*hash(ce+id+1.),.3+.4*hash(ce+id+2.));
    vec2 sr=(ce+.5)*4.6;float ms=(sr.x>999.||sr.y<0.)?0.:texture2D(X,sr/S).b;
    float zs=smoothstep(560.,900.,sr.x)*(1.-smoothstep(560.,800.,sr.y));
    ash+=step(.80,hh)*smoothstep(.30,.62,noise(ce*.11+id))*exp(-dot(f,f)*(7.+26.*fract(hh*91.)))*ms*zs*smoothstep(0.,.12,ag)*(1.-ag)*(.4+hh);}
  vec2 g=vec2(at(q+vec2(7.,0.)).g-at(q-vec2(7.,0.)).g,at(q+vec2(0.,7.)).g-at(q-vec2(0.,7.)).g)*9.;
  vec2 k=vec2(at(q+vec2(1.6,0.)).r-at(q-vec2(1.6,0.)).r,at(q+vec2(0.,1.6)).r-at(q-vec2(0.,1.6)).r)*1.5;
  vec3 n=normalize(vec3(-g-k,1.));
  // 月は像の背後。像より遠いので、視点と逆に少しだけ動く
  vec2 mo=(R.x>R.y*.8?vec2(70.,190.):vec2(500.,40.))-V*26.;vec2 dm=q0-mo;float r=length(dm);
  vec3 night=vec3(.006,.010,.020),blue=vec3(.30,.46,.70),pearl=vec3(.86,.92,1.),rose=vec3(.52,.55,.80);
  vec2 b=q0/700.;
  float mist=fbm(b*vec2(1.5,2.6)+vec2(T*.06,-T*.03)+fbm(b*2.6+T*.05));
  float veil=fbm(b*vec2(1.1,3.4)+vec2(-T*.045,T*.015)+mist*.6);
  // 月：縁のやわらかな円と、海の模様
  vec3 col=night+blue*.045*mist;
  float cloud=smoothstep(.38,.66,veil+.10*sin(q0.y*.012));
  float glow=exp(-r*r/(400.*400.));
  col+=mix(blue,pearl,.3)*glow*(.05+.80*mist*mist);
  col+=blue*cloud*.16*exp(-r/330.);
  // 星
  vec2 sc=floor(q0/34.);float sh=hash(sc+.5);vec2 sf=fract(q0/34.)-vec2(.2+.6*hash(sc+2.),.2+.6*hash(sc+5.));
  col+=pearl*step(.80,sh)*exp(-dot(sf,sf)*34.*34./(1.1+sh))*(.35+.4*sin(T*(.8+2.*fract(sh*37.))+sh*90.))*(1.-smoothstep(0.,700.,q0.y));
  // 像にさえぎられて生まれる光の筋
  float shaft=0.;vec2 st=(mo-q0)/12.;float jit=hash(gl_FragCoord.xy+fract(T));
  for(int i=0;i<12;i++){vec2 u=q0+st*(float(i)+jit)*.9;float o=(u.x>999.||u.y>1311.||u.x<0.)?0.:texture2D(X,u/S).b*smoothstep(0.,160.,u.y);shaft+=1.-o;}
  shaft/=12.;
  float ray=.8;
  float beam=mix(.35,1.,shaft)*ray*exp(-r*r/(520.*520.))*(.05+1.0*mist);
  // 像：月の逆光と、足もとからまわる淡い光
  float o=T*.42;
  vec3 L=normalize(vec3(-dm/420.*vec2(1.,1.)+V*.5,.30));
  vec3 K=normalize(vec3(cos(o)*1.15+V.x*.8,-.35+.45*sin(o*.7),.62));
  vec2 spot=vec2(430.+430.*cos(o),560.+380.*sin(o*.7))+V*160.;
  float fall=exp(-pow(length((q-spot)*vec2(1.,.8))/470.,2.));
  float lum=pow(t.r,1.45);
  float rim=pow(clamp(1.-n.z,0.,1.),1.3)*max(dot(n.xy,normalize(-dm+.01)),0.);
  float d1=max(dot(n,L),0.),d2=max(dot(n,K),0.);
  vec3 body=lum*(blue*.13+pearl*2.3*pow(d1,1.5)*exp(-r/640.)+mix(blue,pearl,.72)*1.75*pow(d2,1.6)*(.10+1.05*fall))
    +pearl*rim*3.2*exp(-r/430.)+pearl*pow(max(dot(n,normalize(K+vec3(0.,0.,1.))),0.),26.)*fall*(.04+.32*t.r);
  col=mix(col,body,m);
  col+=mix(blue,pearl,.4)*beam*mix(.34,.16,m);
  col+=pearl*ash*(1.5+.8*glow);
  // 足もとに満ちる霧
  float low=smoothstep(560.,1240.,q0.y+90.*mist);
  col=mix(col,blue*.10+pearl*.62*mist*veil,clamp(low*(.05+1.35*veil),0.,.9));
  // 光の粒：下から上へ、ほどけた翼からも流れる
  float u=R.x/1080.;vec2 z=p/u;
  float near=.18+1.1*smoothstep(-100.,1100.,q0.y)+.6*glow;
  float o1=orb(z+V*70.,170.,3.2,34.),o2=orb(z+V*140.+400.,310.,6.5,58.),o3=orb(z+V*30.+90.,96.,1.7,20.);
  col+=(mix(pearl,rose,.4)*o1+mix(pearl,blue,.35)*o2*.8+pearl*o3*.7)*near*.62;
  col=1.-exp(-max(col,0.)*1.45);
  col+=(jit-.5)/110.;
  gl_FragColor=vec4(col,1.);
}

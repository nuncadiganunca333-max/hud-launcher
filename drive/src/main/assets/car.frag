precision highp float;varying vec3 vp;varying vec3 vn;varying float vm;uniform vec3 E;uniform float mir;uniform float T;uniform float S;uniform float gl0;
float hs(float a){return fract(sin(a*91.7)*4375.5);}
vec3 env(vec3 r){float up=smoothstep(-.15,1.,r.z);vec3 c=mix(vec3(.018,.019,.021),vec3(.10,.105,.115),up);
c+=vec3(.10,.105,.12)*exp(-pow((r.z-.08)/.16,2.));
if(r.z>.05){vec2 p=r.xy/r.z;
float box=(1.-smoothstep(.9,1.5,abs(p.y)))*(1.-smoothstep(2.2,3.6,abs(p.x)));c+=vec3(.95,.97,1.)*box*.55;
c+=vec3(1.)*exp(-pow((abs(p.y)-2.7)/.22,2.))*exp(-abs(p.x)*.12)*.55;
c+=vec3(.95,.98,1.)*exp(-pow((p.x+p.y*.35+9.*sin(T*.32))/.32,2.))*exp(-length(p)*.08)*.55;}
return c;}
float soft(vec3 n){return .10+.52*pow(max(0.,n.z*.5+.5),1.6)+.40*max(0.,dot(n,normalize(vec3(-.45,-.75,.55))))+.10*max(0.,dot(n,normalize(vec3(.6,.7,.3))));}
void main(){vec3 v=normalize(E-vp);
if(vm>3.5&&vm<4.5){float d=length(vp.xy*vec2(.8,1.));float a=1.-smoothstep(1.4,5.4,d);a*=smoothstep(.165,.245,v.z);
float sh=1.-.93*exp(-pow(max(0.,length(max(abs(vp.xy)-vec2(2.05,.72),0.)))/.42,2.));
vec3 col=(vec3(.012,.0125,.0135)+vec3(.060,.062,.068)*exp(-d*d*.085))*sh;
float ln=floor(vp.y*3.),fy=fract(vp.y*3.)-.5,q=hs(ln+3.),dx=fract(vp.x*.10-S*(.10+.14*q)+q*7.);
float st=smoothstep(.5,1.,dx)*(1.-smoothstep(.985,1.,dx))*exp(-fy*fy*260.)*step(.5,q)*step(1.15,abs(vp.y));
col+=vec3(.75,.80,.88)*st*.22*(1.-smoothstep(2.6,5.4,d));
col+=vec3(.8,.05,.04)*gl0*exp(-pow(length((vp.xy-vec2(3.,0.))/vec2(.7,1.)),2.))*.10;
col+=vec3(.75,.85,1.)*gl0*exp(-pow(length((vp.xy-vec2(-3.3,0.))/vec2(1.,1.1)),2.))*.13;
gl_FragColor=vec4(col*a,a*.74);return;}
vec3 n=normalize(vn);float nv=dot(n,v);if(nv<0.&&vm>.5){n=-n;nv=-nv;}
float fr=.04+.96*pow(1.-max(0.,nv),5.);vec3 col;
if(vm<.5){float rw=min(length(vp.xz-vec2(-1.5,.43)),length(vp.xz-vec2(1.5,.43)));
if(rw<.465){if(abs(vp.y)>.62)discard;gl_FragColor=vec4(.002,.002,.003,1.);return;}
if(nv<0.){gl_FragColor=vec4(.002,.002,.003,1.);return;}
float side=smoothstep(.70,.80,abs(vp.y));
float clad=max(1.-smoothstep(.335,.345,vp.z),(1.-smoothstep(.505,.512,rw))*side);
float vent=(1.-smoothstep(.62,.63,abs(vp.y)))*step(vp.x,-2.1)*smoothstep(.395,.403,vp.z)*(1.-smoothstep(.50,.508,vp.z))+step(1.9,vp.x)*(1.-smoothstep(.50,.508,vp.z));
vec3 paint=vec3(.80,.81,.82)*soft(n)+env(reflect(-v,n))*(.10+.9*fr);
float dr=max(exp(-pow((vp.x-.42)/.0075,2.)),max(exp(-pow((vp.x+.72)/.0075,2.)),exp(-pow((vp.x-1.32)/.0075,2.))*step(.80,vp.z)))*side*step(.36,vp.z);
float hood=exp(-pow((abs(vp.y)-.74+.10*(vp.x+2.4))/.007,2.))*step(.7,n.z)*step(vp.x,-.95)*step(-2.2,vp.x);
float hd=side*exp(-pow((vp.z-.93)/.013,2.))*(step(abs(vp.x-.24),.085)+step(abs(vp.x-1.13),.085));
paint*=1.-.72*min(1.,dr+hood*.6)-.55*min(1.,hd);
vec3 black=vec3(.010,.0105,.011)*(.5+soft(n))+env(reflect(-v,n))*(.05+.5*fr);
col=mix(paint,black,max(clad,vent));}
else if(vm<1.5){vec3 e=env(reflect(-v,n));
vec3 glass=vec3(.006,.007,.008)+e*(.16+.84*fr);
float zz=vp.z-1.;float sd=step(.60,abs(vp.y));
float pl=exp(-pow((vp.x-.42-zz*.12)/.022,2.))*sd;
glass*=1.-.9*pl;
float line=exp(-pow((vp.z-1.112)/.010,2.))*sd;
col=glass+vec3(.55)*line*.25;
float rear=smoothstep(1.55,1.62,vp.x+zz*.55)*sd;vec3 paint=vec3(.80,.81,.82)*soft(n)+e*(.10+.9*fr);
float rail=smoothstep(.70,.80,abs(n.y)+.35)*0.;
col=mix(col,paint,max(rear,rail));}
else if(vm<2.5){col=vec3(.012)*(.4+soft(n));}
else if(vm<3.5){vec2 w=vec2(vp.x<0.?-1.5:1.5,.43);vec2 d=vp.xz-w;float r=length(d),a=atan(d.y,d.x)+S*1.6;
float sp=smoothstep(.10,.55,cos(a*7.))*smoothstep(.07,.1,r)*(1.-smoothstep(.325,.335,r));float rim=smoothstep(.318,.325,r)*(1.-smoothstep(.342,.35,r));float hub=1.-smoothstep(.06,.07,r);
col=vec3(.007,.007,.008)+(sp*.9+hub+rim*1.1)*vec3(.17,.175,.185)*(.55+.7*(d.y+.43));}
else{vec3 e=env(reflect(-v,n));col=vec3(.80,.81,.82)*soft(n)+e*(.10+.9*fr);}
float k=mir<0.?.55*exp(-vp.z*1.1):1.;
col=pow(1.-exp(-col*1.75),vec3(.88));gl_FragColor=vec4(col*k,1.);}

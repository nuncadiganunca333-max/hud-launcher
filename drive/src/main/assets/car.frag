precision highp float;varying vec3 vp;varying vec3 vn;varying float vm;uniform vec3 E;uniform float mir;uniform float T;uniform float S;uniform float gl0;
float hs(float a){return fract(sin(a*91.7)*4375.5);}
vec3 env(vec3 r){vec3 c=vec3(.006,.009,.014);
c+=vec3(.30,.50,.78)*exp(-pow((r.z-.05)/.11,2.))*.5;
if(r.z>.04){vec2 p=r.xy/r.z;float fd=exp(-length(p)*.10);
float d=fract(p.x*.16-S*.16);float seg=smoothstep(0.,.06,d)*(1.-smoothstep(.55,.72,d));
c+=vec3(.86,.94,1.)*exp(-pow((abs(p.y)-1.25)/.17,2.))*(.18+1.5*seg)*fd;
c+=vec3(.45,.68,1.)*exp(-pow((abs(p.y)-3.6)/.35,2.))*(.12+.7*seg)*fd;
c+=vec3(.7,.85,1.)*exp(-pow((p.x+7.*sin(T*.45))/.30,2.))*.5*fd;}
return c;}
void main(){vec3 v=normalize(E-vp);
if(vm>3.5){float d=length(vp.xy);float a=1.-smoothstep(2.2,6.2,d);a*=a;
float sh=1.-.9*exp(-pow(max(0.,length(max(abs(vp.xy)-vec2(2.,.75),0.)))/.35,2.));
float ln=floor(vp.y*4.5),fy=fract(vp.y*4.5)-.5,q=hs(ln+3.);float dx=fract(vp.x*.10-S*(.12+.16*q)+q*7.);
float st=smoothstep(.45,1.,dx)*(1.-smoothstep(.985,1.,dx))*exp(-fy*fy*180.)*step(.45,q)*step(1.05,abs(vp.y));
vec3 col=vec3(.012,.018,.026)+vec3(.05,.10,.17)*exp(-d*d*.09)*sh+mix(vec3(.55,.75,1.),vec3(1.,.22,.18),step(.93,q))*st*.75*(1.-smoothstep(3.,6.5,d));
col+=vec3(.9,.06,.04)*gl0*exp(-pow(length((vp.xy-vec2(3.1,0.))/vec2(.9,1.1)),2.))*.30;
col+=vec3(.35,.6,1.)*gl0*exp(-pow(length((vp.xy-vec2(-3.4,0.))/vec2(1.1,1.2)),2.))*.32;
gl_FragColor=vec4(col*a,a*.80);return;}
vec3 n=normalize(vn);
if(vm<.5){for(int i=0;i<2;i++){vec2 w=vec2(i==0?-1.5:1.5,.43);if(length(vp.xz-w)<.52){if(abs(vp.y)>.5&&length(vp.xz-w)<.5)discard;if(abs(vp.y)<=.5){gl_FragColor=vec4(.003,.004,.006,1.);return;}}}}
float nv=dot(n,v);vec3 col;
if(vm>1.5&&vm<2.5){col=vec3(.008,.010,.013)+.03*env(reflect(-v,n));}
else if(vm>2.5){vec2 w=vec2(vp.x<0.?-1.5:1.5,.43);vec2 d=vp.xz-w;float r=length(d),a=atan(d.y,d.x)+S*2.2;
float sp=smoothstep(.45,.75,cos(a*5.))*smoothstep(.06,.1,r)*(1.-smoothstep(.31,.33,r));float rim=exp(-pow((r-.325)/.012,2.));float hub=1.-smoothstep(.05,.065,r);
col=vec3(.006,.008,.011)+sp*vec3(.10,.13,.17)+hub*vec3(.10,.13,.17)+rim*vec3(.55,.75,1.)*.7;}
else if(nv<0.&&vm<.5){col=vec3(.004,.005,.007);}
else{if(nv<0.){n=-n;nv=-nv;}
float fr=pow(1.-nv,4.);vec3 e=env(reflect(-v,n));
if(vm>.5){col=vec3(.004,.006,.009)+e*(.30+.7*fr);float pl=exp(-pow((vp.x-.42-(vp.z-1.)*.12)/.018,2.));col=mix(col,vec3(.002),pl*step(.62,abs(vp.y)));col+=vec3(.6,.8,1.)*exp(-pow((vp.z-1.115)/.012,2.))*step(.6,abs(vp.y))*.35;}
else{vec3 pa=vec3(.018,.026,.038);col=pa*(.4+.9*max(0.,n.z))+e*(.62+.6*fr);
float sd=step(.75,abs(vp.y));float dr=exp(-pow((vp.x-.42)/.009,2.))+exp(-pow((vp.x+.72)/.009,2.))+exp(-pow((vp.x-1.32)/.009,2.))*step(.85,vp.z);col*=1.-.75*sd*min(1.,dr)*step(.34,vp.z);
col+=vec3(.35,.6,1.)*exp(-pow((vp.z-.30)/.018,2.))*sd*step(abs(vp.x),.98)*.35;}
col+=vec3(.30,.55,.95)*pow(1.-nv,5.)*.55;}
float k=mir<0.?.42*exp(-vp.z*1.1):1.;
col=1.-exp(-col*1.9);gl_FragColor=vec4(col*k,1.);}

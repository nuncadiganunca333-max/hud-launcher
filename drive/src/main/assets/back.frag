precision highp float;
uniform vec2 R;uniform vec3 G;
vec3 h(float r,float g,float b){return vec3(r,g,b)/255.;}
void main(){vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
float t=p.y/G.y;vec3 c;
if(t<1.)c=t<.6?mix(h(4.,5.,7.),h(12.,18.,24.),t/.6):mix(h(12.,18.,24.),h(22.,32.,42.),(t-.6)/.4);
else{float s=(p.y-G.y)/(R.y-G.y);c=s<.2?mix(h(22.,32.,42.),h(9.,12.,16.),s/.2):mix(h(9.,12.,16.),h(3.,4.,5.),(s-.2)/.8);}
float d=length(vec2(p.x-G.x,(p.y-G.y)/.34))/G.z;
c+=d<.4?mix(h(90.,130.,180.)*.34,h(70.,110.,165.)*.18,d/.4):h(70.,110.,165.)*.18*max(0.,1.-(d-.4)/.6);
c+=(fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)-.5)/170.;
gl_FragColor=vec4(c,1.);}

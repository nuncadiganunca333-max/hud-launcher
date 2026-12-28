precision highp float;
uniform vec2 R;uniform vec3 G;
void main(){vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
vec3 c=vec3(20.,21.,24.)/255.;
float d=length(vec2(p.x-G.x,(p.y-G.y)*1.15))/G.z;
c+=vec3(30.,31.,34.)/255.*exp(-d*d*1.5);
c+=(fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453)-.5)/200.;
gl_FragColor=vec4(c,1.);}

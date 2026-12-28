precision highp float;
uniform vec2 R;uniform vec4 Y;uniform float X;uniform float A;
void main(){vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
float m=mix(1.,0.,smoothstep(Y.x,Y.y,p.y));
m*=mix(1.,0.,smoothstep(X*.88,X,p.x));
m*=1.-A;
gl_FragColor=vec4(vec3(20.,21.,24.)/255.,1.-m);}

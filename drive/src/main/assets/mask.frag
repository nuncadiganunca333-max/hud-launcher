precision highp float;
uniform vec2 R;uniform vec4 Y;uniform float X;uniform float A;
void main(){vec2 p=vec2(gl_FragCoord.x,R.y-gl_FragCoord.y);
float m=mix(1.,.25,smoothstep(Y.x,Y.y,p.y));
m*=mix(1.,.45,smoothstep(X*.86,X,p.x));
m*=1.-.72*A;
gl_FragColor=vec4(0.,0.,0.,m);}

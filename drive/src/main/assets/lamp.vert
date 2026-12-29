attribute vec4 p;uniform float big;uniform float mir;uniform float f;varying float k;
uniform mat3 B;uniform vec3 E;uniform vec4 K;vec4 cam(vec3 p){vec3 q=B*(p-E);return vec4(K.x*q.z+K.z*q.x,K.y*q.z+K.w*q.y,q.z*1.002-0.2,q.z);}
void main(){k=p.w;vec3 q=p.xyz;q.z*=mir;vec4 c=cam(q);c.z-=.0004*c.w;gl_Position=c;gl_PointSize=big*f/c.w;}

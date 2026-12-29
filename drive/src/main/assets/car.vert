attribute vec3 p;attribute vec3 n;attribute float m;uniform float mir;uniform float op;varying vec3 vp;varying vec3 vn;varying float vm;
uniform mat3 B;uniform vec3 E;uniform vec4 K;vec4 cam(vec3 p){vec3 q=B*(p-E);return vec4(K.x*q.z+K.z*q.x,K.y*q.z+K.w*q.y,q.z*1.002-0.2,q.z);}
void main(){vec3 q=p;vec3 k=n;if(m>0.5&&m<1.5&&p.x>1.1&&abs(p.y)<9.){float a=op*0.85,c=cos(a),s=sin(a);vec2 d=q.xz-vec2(1.1,1.56);q.xz=vec2(1.1,1.56)+vec2(c*d.x-s*d.y,s*d.x+c*d.y);k.xz=vec2(c*n.x-s*n.z,s*n.x+c*n.z);}vp=q;vn=k;vm=m;if(m<3.5)q.z*=mir;gl_Position=cam(q);}

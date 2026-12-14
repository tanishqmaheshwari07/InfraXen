import { useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import { createNeutralStudioEnv } from './studioEnv';

/**
 * Flagship Sign-In 3D WebGL scene: 6 cursor-reactive morphing icosahedron droplets
 * over 4 tilted concentric floor rings.
 */
export function SignInLiquidScene() {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const [visible, setVisible] = useState(false);

  useEffect(() => {
    const timer = setTimeout(() => setVisible(true), 220);
    const canvas = canvasRef.current;
    if (!canvas) return () => clearTimeout(timer);

    const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    let renderer: THREE.WebGLRenderer;
    let envTex: THREE.Texture;
    const scene = new THREE.Scene();
    try {
      renderer = new THREE.WebGLRenderer({ canvas, alpha: true, antialias: true });
      envTex = createNeutralStudioEnv(renderer);
      scene.environment = envTex;
    } catch {
      return () => clearTimeout(timer);
    }

    const camera = new THREE.PerspectiveCamera(42, 1, 0.1, 100);
    camera.position.set(0, 0.5, 13);

    const resize = () => {
      const w = window.innerWidth;
      const h = window.innerHeight;
      renderer.setSize(w, h, false);
      renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
      camera.aspect = w / (h || 1);
      camera.updateProjectionMatrix();
    };
    resize();
    window.addEventListener('resize', resize);

    const ambient = new THREE.AmbientLight(0xffffff, 0.35);
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.25);
    keyLight.position.set(5, 8, 9);
    const rimLight = new THREE.DirectionalLight(0xd4d4d4, 0.75);
    rimLight.position.set(-7, -4, 6);
    const cursorLight = new THREE.PointLight(0xffffff, 0.85, 20);
    cursorLight.position.set(0, 0, 5);
    scene.add(ambient, keyLight, rimLight, cursorLight);

    const blobMat = new THREE.MeshStandardMaterial({
      color: 0xe5e3df,
      roughness: 0.16,
      metalness: 0.18,
      envMapIntensity: 1.3,
    });
    const ringMat = new THREE.MeshBasicMaterial({
      color: 0xc4c1bc,
      transparent: true,
      opacity: 0.65,
      side: THREE.DoubleSide,
    });

    const floorGroup = new THREE.Group();
    floorGroup.position.set(0, -3.5, -2.5);
    floorGroup.rotation.x = -Math.PI / 2.35;
    const ringGeos = [2.4, 4.0, 5.8, 7.8].map((radius) => {
      const geo = new THREE.RingGeometry(radius, radius + 0.035, 96);
      floorGroup.add(new THREE.Mesh(geo, ringMat));
      return geo;
    });
    scene.add(floorGroup);

    const blobConfigs = [
      { r: 1.05, x: -4.2, y: 1.6, z: -1.5, spd: 0.7, phase: 0.0 },
      { r: 0.82, x: 4.5, y: 1.9, z: -2.0, spd: 0.65, phase: 1.1 },
      { r: 1.2, x: 4.1, y: -1.5, z: -1.2, spd: 0.55, phase: 2.3 },
      { r: 0.7, x: -4.8, y: -1.6, z: -1.8, spd: 0.8, phase: 3.4 },
      { r: 0.58, x: -2.6, y: 2.8, z: -2.8, spd: 0.75, phase: 4.5 },
      { r: 0.64, x: 2.8, y: -2.7, z: -2.4, spd: 0.68, phase: 5.4 },
    ];

    const blobs = blobConfigs.map((cfg) => {
      const geo = new THREE.IcosahedronGeometry(cfg.r, 4);
      const pos = geo.attributes.position;
      const basePos = new Float32Array(pos.array.length);
      basePos.set(pos.array as Float32Array);
      const mesh = new THREE.Mesh(geo, blobMat);
      mesh.position.set(cfg.x, cfg.y, cfg.z);
      scene.add(mesh);
      return { ...cfg, geo, basePos, mesh };
    });

    let targetTiltX = 0;
    let targetTiltY = 0;
    let tiltX = 0;
    let tiltY = 0;
    const cursorWorld = new THREE.Vector3(0, 0, -1.8);

    const onMouseMove = (e: MouseEvent) => {
      const nx = (e.clientX / (window.innerWidth || 1) - 0.5) * 2;
      const ny = -(e.clientY / (window.innerHeight || 1) - 0.5) * 2;
      targetTiltX = nx;
      targetTiltY = ny;
      cursorWorld.set(nx * 6.5, ny * 4.0, -1.8);
    };

    window.addEventListener('mousemove', onMouseMove);

    const clock = new THREE.Clock();
    let rafId = 0;
    let disposed = false;

    const animate = () => {
      if (disposed) return;
      rafId = requestAnimationFrame(animate);
      if (document.hidden) return;
      const t = clock.getElapsedTime();

      if (!prefersReduced) {
        tiltX += (targetTiltX - tiltX) * 0.08;
        tiltY += (targetTiltY - tiltY) * 0.08;

        floorGroup.rotation.x = -Math.PI / 2.35 + tiltY * 0.08;
        floorGroup.rotation.y = tiltX * 0.1;
        cursorLight.position.x = tiltX * 6.0;
        cursorLight.position.y = tiltY * 3.8;

        blobs.forEach((b) => {
          const dist = Math.hypot(b.x - cursorWorld.x, b.y - cursorWorld.y);
          const prox = Math.max(0, 1 - dist / 4.2);
          const amp = 0.09 + prox * 0.06;

          const pos = b.geo.attributes.position;
          const arr = pos.array as Float32Array;
          const base = b.basePos;
          for (let i = 0; i < arr.length; i += 3) {
            const bx = base[i];
            const by = base[i + 1];
            const bz = base[i + 2];
            const disp =
              1 +
              amp *
                Math.sin(bx * 2.2 + t * b.spd * 2.0 + b.phase) *
                Math.cos(by * 2.0 + t * b.spd * 1.6) *
                Math.sin(bz * 2.2 + t * b.spd * 1.3);
            arr[i] = bx * disp;
            arr[i + 1] = by * disp;
            arr[i + 2] = bz * disp;
          }
          pos.needsUpdate = true;
          b.geo.computeVertexNormals();

          const pullX = (cursorWorld.x - b.x) * prox * 0.14;
          const pullY = (cursorWorld.y - b.y) * prox * 0.14;
          b.mesh.position.y = b.y + Math.sin(t * b.spd + b.phase) * 0.35 + pullY;
          b.mesh.position.x = b.x + Math.cos(t * b.spd * 0.7 + b.phase) * 0.25 + pullX;
        });
      }

      renderer.render(scene, camera);
    };

    animate();

    return () => {
      disposed = true;
      clearTimeout(timer);
      cancelAnimationFrame(rafId);
      window.removeEventListener('resize', resize);
      window.removeEventListener('mousemove', onMouseMove);
      ringGeos.forEach((g) => g.dispose());
      blobs.forEach((b) => b.geo.dispose());
      blobMat.dispose();
      ringMat.dispose();
      envTex.dispose();
      renderer.dispose();
    };
  }, []);

  return (
    <canvas
      ref={canvasRef}
      aria-hidden="true"
      className={`absolute inset-0 w-full h-full pointer-events-none z-0 transition-opacity duration-900 ease-out ${
        visible ? 'opacity-100' : 'opacity-0'
      }`}
    />
  );
}

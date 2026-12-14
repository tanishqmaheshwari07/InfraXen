import { useEffect, useRef, type RefObject } from 'react';
import * as THREE from 'three';
import { createNeutralStudioEnv } from './studioEnv';

interface HeroOrbitalSceneProps {
  containerRef: RefObject<HTMLElement | null>;
}

/**
 * Flagship Hero 3D WebGL scene: central anchor sphere + 6 raycasted orbital spheres
 * with cursor studio point lighting, pointer deflection, and scroll parallax.
 */
export function HeroOrbitalScene({ containerRef }: HeroOrbitalSceneProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    const heroEl = containerRef.current;
    if (!canvas || !heroEl) return;

    const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    let renderer: THREE.WebGLRenderer;
    let envTex: THREE.Texture;
    const scene = new THREE.Scene();
    try {
      renderer = new THREE.WebGLRenderer({ canvas, alpha: true, antialias: true });
      envTex = createNeutralStudioEnv(renderer);
      scene.environment = envTex;
    } catch {
      return;
    }

    const camera = new THREE.PerspectiveCamera(42, 1, 0.1, 100);
    camera.position.set(0, 0, 13.5);

    const resize = () => {
      const parent = canvas.parentElement;
      const w = parent?.clientWidth || window.innerWidth;
      const h = parent?.clientHeight || 680;
      renderer.setSize(w, h, false);
      renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
      camera.aspect = w / (h || 1);
      camera.updateProjectionMatrix();
    };
    resize();

    const resizeObserver = new ResizeObserver(resize);
    if (canvas.parentElement) resizeObserver.observe(canvas.parentElement);

    const ambient = new THREE.AmbientLight(0xffffff, 0.35);
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.25);
    keyLight.position.set(6, 9, 10);
    const rimLight = new THREE.DirectionalLight(0xd4d4d4, 0.75);
    rimLight.position.set(-8, -5, 6);
    const cursorLight = new THREE.PointLight(0xffffff, 0.85, 22);
    cursorLight.position.set(0, 0, 6);
    scene.add(ambient, keyLight, rimLight, cursorLight);

    const rootGroup = new THREE.Group();
    scene.add(rootGroup);

    const anchorGeo = new THREE.SphereGeometry(2.7, 56, 56);
    const anchorMat = new THREE.MeshStandardMaterial({
      color: 0xf2f1ee,
      roughness: 0.22,
      metalness: 0.14,
      envMapIntensity: 1.3,
    });
    const anchor = new THREE.Mesh(anchorGeo, anchorMat);
    anchor.position.set(0, 0.1, -2.0);
    rootGroup.add(anchor);

    const satelliteSpecs = [
      { r: 0.95, rx: 5.4, ry: 2.3, rz: 1.6, spd: 0.26, phase: 0.2, yOff: 1.4 },
      { r: 0.72, rx: 6.1, ry: 2.8, rz: 2.0, spd: 0.22, phase: 1.4, yOff: -0.9 },
      { r: 1.15, rx: 5.0, ry: 2.0, rz: 1.4, spd: 0.19, phase: 2.6, yOff: 0.8 },
      { r: 0.52, rx: 4.5, ry: 3.1, rz: 1.8, spd: 0.31, phase: 3.8, yOff: -1.6 },
      { r: 0.84, rx: 6.4, ry: 1.9, rz: 2.2, spd: 0.21, phase: 4.9, yOff: 1.9 },
      { r: 0.6, rx: 4.9, ry: 2.5, rz: 1.5, spd: 0.28, phase: 5.7, yOff: -0.4 },
    ];

    const satellites = satelliteSpecs.map((cfg) => {
      const geo = new THREE.SphereGeometry(cfg.r, 40, 40);
      const mat = new THREE.MeshStandardMaterial({
        color: 0xd8d6d2,
        roughness: 0.2,
        metalness: 0.18,
        envMapIntensity: 1.35,
      });
      const mesh = new THREE.Mesh(geo, mat);
      rootGroup.add(mesh);
      return {
        ...cfg,
        geo,
        mat,
        mesh,
        scale: 1,
        deflectX: 0,
        deflectY: 0,
      };
    });

    const raycaster = new THREE.Raycaster();
    const pointerNDC = new THREE.Vector2(99, 99);
    const cursorPlane = new THREE.Plane(new THREE.Vector3(0, 0, 1), 2.0);
    const cursorWorld = new THREE.Vector3(0, 0, -2.0);
    const interactiveMeshes: THREE.Object3D[] = [anchor, ...satellites.map((s) => s.mesh)];

    let hoveredMesh: THREE.Object3D | null = null;
    let mx = 0;
    let my = 0;
    let cursorLightX = 0;
    let cursorLightY = 0;
    let targetLightX = 0;
    let targetLightY = 0;
    let anchorScaleVal = 1;

    const onHeroMouseMove = (e: MouseEvent) => {
      const rect = heroEl.getBoundingClientRect();
      pointerNDC.x = ((e.clientX - rect.left) / (rect.width || 1)) * 2 - 1;
      pointerNDC.y = -((e.clientY - rect.top) / (rect.height || 1)) * 2 + 1;
      raycaster.setFromCamera(pointerNDC, camera);
      raycaster.ray.intersectPlane(cursorPlane, cursorWorld);
      targetLightX = cursorWorld.x;
      targetLightY = cursorWorld.y;

      const hits = raycaster.intersectObjects(interactiveMeshes, false);
      hoveredMesh = hits.length ? hits[0].object : null;
    };

    const onHeroMouseLeave = () => {
      pointerNDC.set(99, 99);
      hoveredMesh = null;
      targetLightX = 0;
      targetLightY = 0;
    };

    const onWindowMouseMove = (e: MouseEvent) => {
      mx = (e.clientX / (window.innerWidth || 1) - 0.5) * 0.85;
      my = -(e.clientY / (window.innerHeight || 1) - 0.5) * 0.55;
    };

    heroEl.addEventListener('mousemove', onHeroMouseMove);
    heroEl.addEventListener('mouseleave', onHeroMouseLeave);
    window.addEventListener('mousemove', onWindowMouseMove);

    const clock = new THREE.Clock();
    let rafId = 0;
    let disposed = false;
    let heroInView = true;

    const visibilityObserver =
      typeof IntersectionObserver !== 'undefined'
        ? new IntersectionObserver(
            (entries) => {
              heroInView = entries.some((entry) => entry.isIntersecting);
            },
            { threshold: 0.01 },
          )
        : null;
    visibilityObserver?.observe(heroEl);

    const animate = () => {
      if (disposed) return;
      rafId = requestAnimationFrame(animate);
      if (!heroInView || document.hidden) return;

      const t = clock.getElapsedTime();
      const scrollRatio = Math.min(1, Math.max(0, window.scrollY / 700));

      if (!prefersReduced) {
        rootGroup.position.x += (mx - rootGroup.position.x) * 0.045;
        rootGroup.position.y += (my - rootGroup.position.y) * 0.045;

        cursorLightX += (targetLightX - cursorLightX) * 0.09;
        cursorLightY += (targetLightY - cursorLightY) * 0.09;
        cursorLight.position.x = cursorLightX;
        cursorLight.position.y = cursorLightY;

        const targetAnchorScale = hoveredMesh === anchor ? 1.06 : 1.0;
        anchorScaleVal += (targetAnchorScale - anchorScaleVal) * 0.14;
        const targetAnchorRough = hoveredMesh === anchor ? 0.14 : 0.22;
        anchorMat.roughness += (targetAnchorRough - anchorMat.roughness) * 0.1;

        anchor.position.y = 0.1 - scrollRatio * 1.1;
        const aScale = (1 + scrollRatio * 0.08) * anchorScaleVal;
        anchor.scale.set(aScale, aScale, aScale);

        const spread = 1 + scrollRatio * 0.38;
        satellites.forEach((s) => {
          const a = t * s.spd + s.phase;
          const bx = Math.cos(a) * s.rx * spread;
          const by = Math.sin(a) * s.ry + s.yOff - scrollRatio * 0.6;
          const bz = Math.sin(a * 0.8) * s.rz - 2.2;

          let targetDefX = 0;
          let targetDefY = 0;
          const dx = bx - cursorWorld.x;
          const dy = by - cursorWorld.y;
          const dist = Math.hypot(dx, dy);
          if (pointerNDC.x < 50 && dist < 3.0 && dist > 0.01) {
            const push = ((3.0 - dist) / 3.0) * 0.75;
            targetDefX = (dx / dist) * push;
            targetDefY = (dy / dist) * push;
          }
          s.deflectX += (targetDefX - s.deflectX) * 0.12;
          s.deflectY += (targetDefY - s.deflectY) * 0.12;

          const isHov = hoveredMesh === s.mesh;
          const targetScale = isHov ? 1.14 : 1.0;
          s.scale += (targetScale - s.scale) * 0.14;
          const targetRough = isHov ? 0.11 : 0.2;
          s.mat.roughness += (targetRough - s.mat.roughness) * 0.12;

          s.mesh.position.set(bx + s.deflectX, by + s.deflectY, bz);
          s.mesh.scale.set(s.scale, s.scale, s.scale);
        });
      } else {
        satellites.forEach((s) => {
          s.mesh.position.set(Math.cos(s.phase) * s.rx, Math.sin(s.phase) * s.ry + s.yOff, -2.2);
        });
      }

      renderer.render(scene, camera);
    };

    animate();

    return () => {
      disposed = true;
      cancelAnimationFrame(rafId);
      visibilityObserver?.disconnect();
      resizeObserver.disconnect();
      heroEl.removeEventListener('mousemove', onHeroMouseMove);
      heroEl.removeEventListener('mouseleave', onHeroMouseLeave);
      window.removeEventListener('mousemove', onWindowMouseMove);
      anchorGeo.dispose();
      anchorMat.dispose();
      satellites.forEach((s) => {
        s.geo.dispose();
        s.mat.dispose();
      });
      envTex.dispose();
      renderer.dispose();
    };
  }, [containerRef]);

  return (
    <canvas
      ref={canvasRef}
      aria-hidden="true"
      className="absolute inset-0 w-full h-full pointer-events-none z-0"
    />
  );
}

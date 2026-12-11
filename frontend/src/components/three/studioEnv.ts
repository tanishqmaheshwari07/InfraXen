import * as THREE from 'three';

/**
 * Generates a neutral studio reflection environment map via PMREMGenerator.
 */
export function createNeutralStudioEnv(renderer: THREE.WebGLRenderer): THREE.Texture {
  const canvas = document.createElement('canvas');
  canvas.width = 512;
  canvas.height = 256;
  const ctx = canvas.getContext('2d');

  if (ctx) {
    const grad = ctx.createLinearGradient(0, 0, 0, 256);
    grad.addColorStop(0.0, '#FFFFFF');
    grad.addColorStop(0.28, '#DFDFDF');
    grad.addColorStop(0.55, '#8F8F8F');
    grad.addColorStop(0.84, '#242424');
    grad.addColorStop(1.0, '#101010');
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, 512, 256);

    ctx.fillStyle = 'rgba(255, 255, 255, 0.92)';
    ctx.fillRect(96, 18, 320, 34);
  }

  const tex = new THREE.CanvasTexture(canvas);
  tex.mapping = THREE.EquirectangularReflectionMapping;
  const pmrem = new THREE.PMREMGenerator(renderer);
  const envTex = pmrem.fromEquirectangular(tex).texture;
  tex.dispose();
  pmrem.dispose();
  return envTex;
}

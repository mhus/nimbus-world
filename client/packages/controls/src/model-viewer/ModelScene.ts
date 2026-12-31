import { Engine } from '@babylonjs/core/Engines/engine';
import { Scene } from '@babylonjs/core/scene';
import { ArcRotateCamera } from '@babylonjs/core/Cameras/arcRotateCamera';
import { HemisphericLight } from '@babylonjs/core/Lights/hemisphericLight';
import { DirectionalLight } from '@babylonjs/core/Lights/directionalLight';
import { Vector3 } from '@babylonjs/core/Maths/math.vector';
import { Color3, Color4 } from '@babylonjs/core/Maths/math.color';
import { CreateLineSystem } from '@babylonjs/core/Meshes/Builders/linesBuilder';
import { ImportMeshAsync } from '@babylonjs/core/Loading/sceneLoader';
import { SkeletonViewer } from '@babylonjs/core/Debug/skeletonViewer';
import type { AbstractMesh } from '@babylonjs/core/Meshes/abstractMesh';
import type { LinesMesh } from '@babylonjs/core/Meshes/linesMesh';
import type { AnimationGroup } from '@babylonjs/core/Animations/animationGroup';
import type { Skeleton } from '@babylonjs/core/Bones/skeleton';
import '@babylonjs/loaders/glTF';

export interface ModelInfo {
  animations: string[];
  materials: string[];
  bones: string[];
  triangles: number;
  /** Width, height and depth in model units, without the scale of an entity model */
  size: { x: number; y: number; z: number };
  /** Lowest point, 0 if the model stands on the ground */
  ground: number;
}

const GRID_COLOR = new Color3(0.45, 0.45, 0.5);

/** Babylon scene that shows one model and plays its animations */
export class ModelScene {
  private readonly engine: Engine;
  private readonly scene: Scene;
  private readonly camera: ArcRotateCamera;
  private readonly resizeObserver: ResizeObserver;
  private meshes: AbstractMesh[] = [];
  private skeletons: Skeleton[] = [];
  private animations: AnimationGroup[] = [];
  private skeletonViewers: SkeletonViewer[] = [];
  private grid: LinesMesh | null = null;
  private current: AnimationGroup | null = null;
  private center = Vector3.Zero();
  private radius = 5;

  constructor(canvas: HTMLCanvasElement) {
    this.engine = new Engine(canvas, true);
    this.scene = new Scene(this.engine);
    this.scene.clearColor = new Color4(0.16, 0.17, 0.2, 1);

    this.camera = new ArcRotateCamera('camera', Math.PI / 4, Math.PI / 2.6, this.radius, Vector3.Zero(), this.scene);
    this.camera.wheelDeltaPercentage = 0.02;
    this.camera.attachControl(canvas, true);

    const sky = new HemisphericLight('sky', new Vector3(0.2, 1, 0.1), this.scene);
    sky.intensity = 1;
    sky.groundColor = new Color3(0.4, 0.4, 0.45);
    const sun = new DirectionalLight('sun', new Vector3(-1, -2, -1).normalize(), this.scene);
    sun.intensity = 1.5;

    this.engine.runRenderLoop(() => this.scene.render());
    this.resizeObserver = new ResizeObserver(() => this.engine.resize());
    this.resizeObserver.observe(canvas);
  }

  async load(data: ArrayBuffer): Promise<ModelInfo> {
    const url = URL.createObjectURL(new Blob([data], { type: 'model/gltf-binary' }));
    try {
      const result = await ImportMeshAsync(url, this.scene, { pluginExtension: '.glb' });
      this.meshes = result.meshes.filter(mesh => mesh.getTotalVertices() > 0);
      this.skeletons = result.skeletons;
      this.animations = result.animationGroups;
    } finally {
      URL.revokeObjectURL(url);
    }
    // The loader starts the first animation
    this.animations.forEach(animation => animation.stop());

    const { min, max } = this.bounds();
    const size = max.subtract(min);
    this.center = min.add(max).scale(0.5);
    this.radius = Math.max(size.length() * 1.3, 0.1);
    this.camera.minZ = this.radius / 200;
    this.camera.maxZ = this.radius * 50;
    this.camera.lowerRadiusLimit = this.radius / 20;
    this.camera.upperRadiusLimit = this.radius * 10;
    this.camera.panningSensibility = 2000 / this.radius;
    this.resetCamera();
    this.createGrid(Math.max(4, Math.ceil(Math.max(size.x, size.z))));

    return {
      animations: this.animations.map(animation => animation.name),
      materials: [...new Set(this.meshes.flatMap(mesh => (mesh.material ? [mesh.material.name] : [])))].sort(),
      bones: [...new Set(this.skeletons.flatMap(skeleton => skeleton.bones.map(bone => bone.name)))],
      triangles: this.meshes.reduce((sum, mesh) => sum + mesh.getTotalIndices() / 3, 0),
      size: { x: size.x, y: size.y, z: size.z },
      ground: min.y,
    };
  }

  play(name: string, loop: boolean, speed: number): void {
    this.current?.stop();
    this.current = this.animations.find(animation => animation.name === name) ?? null;
    this.current?.start(loop, speed);
  }

  setPaused(paused: boolean): void {
    if (!this.current) return;
    if (paused) this.current.pause();
    else this.current.play(this.current.loopAnimation);
  }

  setLoop(loop: boolean): void {
    if (this.current) this.current.loopAnimation = loop;
  }

  setSpeed(speed: number): void {
    if (this.current) this.current.speedRatio = speed;
  }

  isPlaying(): boolean {
    return this.current?.isPlaying ?? false;
  }

  /** Position in the current animation from 0 to 1 */
  getProgress(): number {
    if (!this.current || !this.current.animatables.length) return 0;
    const length = this.current.to - this.current.from;
    return length > 0 ? (this.current.getCurrentFrame() - this.current.from) / length : 0;
  }

  seek(progress: number): void {
    if (!this.current) return;
    this.current.goToFrame(this.current.from + (this.current.to - this.current.from) * progress);
  }

  setWireframe(enabled: boolean): void {
    for (const mesh of this.meshes) {
      if (mesh.material) mesh.material.wireframe = enabled;
    }
  }

  setSkeletonVisible(visible: boolean): void {
    this.skeletonViewers.forEach(viewer => viewer.dispose());
    this.skeletonViewers = [];
    if (!visible) return;
    for (const skeleton of this.skeletons) {
      const mesh = this.meshes.find(candidate => candidate.skeleton === skeleton);
      if (!mesh) continue;
      const viewer = new SkeletonViewer(skeleton, mesh, this.scene, false, 3);
      viewer.isEnabled = true;
      viewer.color = new Color3(1, 0.85, 0.2);
      this.skeletonViewers.push(viewer);
    }
  }

  setGridVisible(visible: boolean): void {
    this.grid?.setEnabled(visible);
  }

  resetCamera(): void {
    this.camera.setTarget(this.center.clone());
    this.camera.alpha = Math.PI / 4;
    this.camera.beta = Math.PI / 2.6;
    this.camera.radius = this.radius;
  }

  dispose(): void {
    this.resizeObserver.disconnect();
    this.scene.dispose();
    this.engine.dispose();
  }

  /** Bounds of the deformed meshes, the bounding info of the loader does not know the skeleton */
  private bounds(): { min: Vector3; max: Vector3 } {
    let min = new Vector3(Infinity, Infinity, Infinity);
    let max = new Vector3(-Infinity, -Infinity, -Infinity);
    for (const mesh of this.meshes) {
      mesh.computeWorldMatrix(true);
      mesh.skeleton?.prepare(true);
      mesh.refreshBoundingInfo({ applySkeleton: true, applyMorph: true });
      const box = mesh.getBoundingInfo().boundingBox;
      min = Vector3.Minimize(min, box.minimumWorld);
      max = Vector3.Maximize(max, box.maximumWorld);
    }
    return { min, max };
  }

  /** One cell is one block for a model with scale 1 */
  private createGrid(half: number): void {
    const lines: Vector3[][] = [];
    for (let i = -half; i <= half; i++) {
      lines.push([new Vector3(i, 0, -half), new Vector3(i, 0, half)]);
      lines.push([new Vector3(-half, 0, i), new Vector3(half, 0, i)]);
    }
    this.grid = CreateLineSystem('grid', { lines }, this.scene);
    this.grid.color = GRID_COLOR;
    this.grid.isPickable = false;
  }
}

/**
 * SpeechBubbleRenderer - Shows what an entity says in a bubble above it
 *
 * The bubble follows the entity and always looks to the camera. It gets bigger with the distance, so it can still be
 * read from some blocks away. An entity has one bubble, a new text replaces the old one.
 */

import { Mesh, MeshBuilder, Scene, type Observer } from '@babylonjs/core';
import { AdvancedDynamicTexture, Control, Rectangle, TextBlock } from '@babylonjs/gui';
import type { ClientEntity } from '@nimbus/shared';
import { RENDERING_GROUPS } from '../config/renderingGroups';
import { wrapText } from '../utils/wrapText';

const LETTERS_PER_LINE = 28;
const LINE_PIXELS = 54;
const FONT_PIXELS = 42;
const PADDING_PIXELS = 28;
const WIDTH_PIXELS = 768;
/** Width in blocks up to READABLE_DISTANCE */
const WIDTH = 2.4;
const READABLE_DISTANCE = 6;
const MAX_SCALE = 3.5;
/** Nobody hears it from farther away */
const MAX_DISTANCE = 40;
/** Above the head, there is the name */
const OFFSET = 0.5;
const DEFAULT_HEIGHT = 1.8;

interface SpeechBubble {
  entity: ClientEntity;
  mesh: Mesh;
  texture: AdvancedDynamicTexture;
  height: number;
  endsAt: number;
}

export class SpeechBubbleRenderer {
  private readonly bubbles: Map<string, SpeechBubble> = new Map();
  private readonly observer: Observer<Scene>;

  constructor(private readonly scene: Scene) {
    this.observer = scene.onBeforeRenderObservable.add(() => this.update());
  }

  show(entity: ClientEntity, text: string, seconds: number): void {
    this.remove(entity.id);
    const lines = wrapText(text, LETTERS_PER_LINE);
    if (lines.length === 0) {
      return;
    }
    const heightPixels = lines.length * LINE_PIXELS + 2 * PADDING_PIXELS;
    const height = (WIDTH * heightPixels) / WIDTH_PIXELS;

    const mesh = MeshBuilder.CreatePlane(`speech_bubble_${entity.id}`, { width: WIDTH, height }, this.scene);
    mesh.billboardMode = Mesh.BILLBOARDMODE_Y;
    mesh.isPickable = false;
    mesh.renderingGroupId = RENDERING_GROUPS.SELECTION_OVERLAY;
    mesh.alwaysSelectAsActiveMesh = true;
    // Who is heard in the fog has to be read in it too
    mesh.applyFog = false;

    const texture = AdvancedDynamicTexture.CreateForMesh(mesh, WIDTH_PIXELS, heightPixels);
    texture.addControl(this.createBubble(lines));
    if (mesh.material) {
      mesh.material.disableDepthWrite = true;
    }

    const bubble = { entity, mesh, texture, height, endsAt: Date.now() + seconds * 1000 };
    this.bubbles.set(entity.id, bubble);
    this.place(bubble);
  }

  private createBubble(lines: string[]): Control {
    const box = new Rectangle();
    box.width = '100%';
    box.height = '100%';
    box.cornerRadius = 32;
    box.thickness = 4;
    box.color = '#2b2117';
    box.background = 'rgba(250, 243, 224, 0.95)';

    const textBlock = new TextBlock();
    textBlock.text = lines.join('\n');
    textBlock.color = '#2b2117';
    textBlock.fontSize = FONT_PIXELS;
    textBlock.lineSpacing = LINE_PIXELS - FONT_PIXELS * 1.17;
    textBlock.textHorizontalAlignment = Control.HORIZONTAL_ALIGNMENT_CENTER;
    textBlock.textVerticalAlignment = Control.VERTICAL_ALIGNMENT_CENTER;
    box.addControl(textBlock);
    return box;
  }

  private update(): void {
    const now = Date.now();
    for (const bubble of this.bubbles.values()) {
      if (now >= bubble.endsAt) {
        this.remove(bubble.entity.id);
      } else {
        this.place(bubble);
      }
    }
  }

  private place(bubble: SpeechBubble): void {
    const camera = this.scene.activeCamera;
    if (!camera) {
      return;
    }
    const { entity, mesh } = bubble;
    const head = entity.currentPosition.y + (entity.model?.dimensions?.walk?.height || DEFAULT_HEIGHT) + OFFSET;
    const eye = camera.globalPosition;
    const distance = Math.hypot(eye.x - entity.currentPosition.x, eye.y - head, eye.z - entity.currentPosition.z);
    const scale = Math.min(MAX_SCALE, Math.max(1, distance / READABLE_DISTANCE));

    mesh.setEnabled(entity.visible && distance <= MAX_DISTANCE);
    mesh.scaling.setAll(scale);
    mesh.position.set(entity.currentPosition.x, head + (bubble.height * scale) / 2, entity.currentPosition.z);
  }

  remove(entityId: string): void {
    const bubble = this.bubbles.get(entityId);
    if (!bubble) {
      return;
    }
    this.bubbles.delete(entityId);
    bubble.texture.dispose();
    bubble.mesh.dispose(false, true);
  }

  dispose(): void {
    this.scene.onBeforeRenderObservable.remove(this.observer);
    for (const entityId of Array.from(this.bubbles.keys())) {
      this.remove(entityId);
    }
  }
}

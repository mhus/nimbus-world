<template>
  <div class="h-screen flex flex-col">
    <header class="flex items-center gap-3 px-4 py-2 bg-base-300 shadow">
      <h1 class="font-bold truncate" :title="assetPath">{{ fileName }}</h1>
      <span class="text-xs text-base-content/60 truncate">{{ worldId }} · {{ assetPath }}</span>
      <div class="flex-1"></div>
      <label class="label cursor-pointer gap-2 text-sm">
        <input v-model="showGrid" type="checkbox" class="checkbox checkbox-xs" /> Grid
      </label>
      <label class="label cursor-pointer gap-2 text-sm">
        <input v-model="showSkeleton" type="checkbox" class="checkbox checkbox-xs" :disabled="!info?.bones.length" /> Skeleton
      </label>
      <label class="label cursor-pointer gap-2 text-sm">
        <input v-model="wireframe" type="checkbox" class="checkbox checkbox-xs" /> Wireframe
      </label>
      <button class="btn btn-sm" @click="modelScene?.resetCamera()">Reset view</button>
      <a v-if="assetUrl" class="btn btn-sm" :href="assetUrl" :download="fileName">Download</a>
    </header>

    <div class="flex-1 flex min-h-0">
      <!-- 3D view -->
      <main class="flex-1 relative min-w-0">
        <canvas ref="canvasRef" class="w-full h-full block outline-none"></canvas>
        <div v-if="loading" class="absolute inset-0 flex items-center justify-center">
          <span class="loading loading-spinner loading-lg"></span>
        </div>
        <div v-if="errorMessage" class="absolute inset-0 flex items-center justify-center p-8">
          <div class="alert alert-error max-w-lg">{{ errorMessage }}</div>
        </div>
      </main>

      <!-- Animations and details -->
      <aside v-if="info" class="w-72 bg-base-200 p-3 overflow-y-auto text-sm space-y-4">
        <section>
          <h2 class="font-semibold mb-2">Animations ({{ info.animations.length }})</h2>
          <p v-if="!info.animations.length" class="text-base-content/60">This model has no animations.</p>
          <template v-else>
            <div class="flex items-center gap-2 mb-2">
              <button class="btn btn-sm btn-primary w-20" :disabled="!animation" @click="togglePlay">{{ playing ? 'Pause' : 'Play' }}</button>
              <label class="label cursor-pointer gap-2">
                <input v-model="loop" type="checkbox" class="checkbox checkbox-xs" /> Loop
              </label>
            </div>
            <input
              class="range range-xs w-full"
              type="range"
              min="0"
              max="1"
              step="0.001"
              :value="progress"
              :disabled="!animation"
              title="Position"
              @input="handleSeek"
            />
            <label class="flex items-center gap-2 my-2">
              Speed
              <input v-model.number="speed" class="range range-xs flex-1" type="range" min="0.1" max="3" step="0.1" />
              <span class="w-8 text-right">{{ speed.toFixed(1) }}</span>
            </label>
            <ul class="space-y-1">
              <li v-for="name in info.animations" :key="name">
                <button
                  class="btn btn-xs btn-block justify-start font-normal"
                  :class="name === animation ? 'btn-primary' : 'btn-ghost'"
                  :title="name"
                  @click="playAnimation(name)"
                >
                  <span class="truncate">{{ name }}</span>
                </button>
              </li>
            </ul>
          </template>
        </section>

        <section>
          <h2 class="font-semibold mb-1">Model</h2>
          <dl class="grid grid-cols-[auto_1fr] gap-x-3">
            <dt>Height</dt><dd>{{ info.size.y.toFixed(2) }}</dd>
            <dt>Width × depth</dt><dd>{{ info.size.x.toFixed(2) }} × {{ info.size.z.toFixed(2) }}</dd>
            <dt>Lowest point</dt><dd>{{ info.ground.toFixed(2) }}</dd>
            <dt>Triangles</dt><dd>{{ info.triangles }}</dd>
          </dl>
          <p class="text-xs text-base-content/60 mt-1">Without the scale of the entity model. One cell of the grid is 1.</p>
        </section>

        <details v-for="list in lists" :key="list.title">
          <summary class="font-semibold cursor-pointer">{{ list.title }} ({{ list.names.length }})</summary>
          <ul class="mt-1 text-xs break-all">
            <li v-for="name in list.names" :key="name">{{ name }}</li>
          </ul>
        </details>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { apiService } from '@/services/ApiService';
import { assetService } from '@/services/AssetService';
import { ModelScene, type ModelInfo } from './ModelScene';

const params = new URLSearchParams(window.location.search);
const worldId = params.get('worldId') ?? '';
const assetPath = params.get('path') ?? '';
const fileName = assetPath.split('/').pop() ?? '';
const assetUrl = worldId && assetPath ? assetService.getAssetUrl(worldId, assetPath) : '';

const canvasRef = ref<HTMLCanvasElement>();
const modelScene = shallowRef<ModelScene | null>(null);
const info = ref<ModelInfo | null>(null);
const loading = ref(false);
const errorMessage = ref('');

const showGrid = ref(true);
const showSkeleton = ref(false);
const wireframe = ref(false);
const animation = ref('');
const playing = ref(false);
const loop = ref(true);
const speed = ref(1);
const progress = ref(0);
let progressRequest = 0;

const lists = computed(() => [
  { title: 'Materials', names: info.value?.materials ?? [] },
  { title: 'Bones', names: info.value?.bones ?? [] },
]);

const playAnimation = (name: string) => {
  animation.value = name;
  modelScene.value?.play(name, loop.value, speed.value);
};

const togglePlay = () => {
  if (playing.value) {
    modelScene.value?.setPaused(true);
  } else if (progress.value > 0 && progress.value < 0.99) {
    modelScene.value?.setPaused(false);
  } else {
    playAnimation(animation.value);
  }
};

const handleSeek = (event: Event) => {
  modelScene.value?.setPaused(true);
  modelScene.value?.seek(Number((event.target as HTMLInputElement).value));
};

const updateProgress = () => {
  playing.value = modelScene.value?.isPlaying() ?? false;
  progress.value = modelScene.value?.getProgress() ?? 0;
  progressRequest = requestAnimationFrame(updateProgress);
};

watch(showGrid, visible => modelScene.value?.setGridVisible(visible));
watch(showSkeleton, visible => modelScene.value?.setSkeletonVisible(visible));
watch(wireframe, enabled => modelScene.value?.setWireframe(enabled));
watch(loop, enabled => modelScene.value?.setLoop(enabled));
watch(speed, value => modelScene.value?.setSpeed(value));

onMounted(async () => {
  document.title = fileName ? `${fileName} - Model Viewer` : 'Model Viewer';
  if (!assetUrl) {
    errorMessage.value = 'The address needs the parameters worldId and path.';
    return;
  }
  loading.value = true;
  try {
    const response = await apiService.getClient().get<ArrayBuffer>(assetUrl, {
      responseType: 'arraybuffer',
      // Assets are cached for a day, show the current file even if it was just replaced
      params: { v: Date.now() },
    });
    modelScene.value = new ModelScene(canvasRef.value!);
    info.value = await modelScene.value.load(response.data);
    const idle = info.value.animations.find(name => /(^|[|_])idle$/i.test(name)) ?? info.value.animations[0];
    if (idle) playAnimation(idle);
    updateProgress();
  } catch (error) {
    console.error('Failed to load model', assetUrl, error);
    errorMessage.value = `The model could not be loaded: ${error instanceof Error ? error.message : error}`;
  } finally {
    loading.value = false;
  }
});

onBeforeUnmount(() => {
  cancelAnimationFrame(progressRequest);
  modelScene.value?.dispose();
});
</script>

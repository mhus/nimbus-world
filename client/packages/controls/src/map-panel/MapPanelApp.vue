<template>
  <div class="min-h-screen flex flex-col bg-gray-900 text-gray-100">
    <!-- Header -->
    <header class="bg-gray-800 shadow-lg border-b border-gray-700">
      <div class="container mx-auto px-4 py-3">
        <div class="flex items-center justify-between">
          <div>
            <h1 class="text-2xl font-bold text-amber-400">Map</h1>
            <p class="text-gray-400 text-sm mt-0.5">{{ hexTitle || hexName || 'Unknown Area' }}</p>
          </div>
          <div class="flex items-center gap-2">
            <!-- Home button -->
            <button
              v-if="!isHome"
              class="p-2 rounded bg-green-700 hover:bg-green-600 transition-colors"
              title="Back to current position"
              @click="goHome()"
            >
              <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M3 12l2-2m0 0l7-7 7 7M5 10v10a1 1 0 001 1h3m10-11l2 2m-2-2v10a1 1 0 01-1 1h-3m-6 0a1 1 0 001-1v-4a1 1 0 011-1h2a1 1 0 011 1v4a1 1 0 001 1m-6 0h6" />
              </svg>
            </button>
            <!-- Back to panels -->
            <a href="/controls/panels.html" class="p-2 rounded bg-gray-700 hover:bg-gray-600 transition-colors" title="Back to Panels">
              <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M10 19l-7-7m0 0l7-7m-7 7h18" />
              </svg>
            </a>
          </div>
        </div>
      </div>
    </header>

    <!-- Loading State -->
    <main v-if="loading" class="flex-1 flex items-center justify-center">
      <div class="text-center">
        <div class="animate-spin rounded-full h-12 w-12 border-b-2 border-amber-400 mx-auto"></div>
        <p class="text-gray-400 mt-4">Loading map...</p>
      </div>
    </main>

    <!-- Error State -->
    <main v-else-if="error" class="flex-1 container mx-auto px-4 py-8">
      <div class="bg-red-900/30 border border-red-700 rounded-lg p-6 text-center">
        <h2 class="text-xl font-bold text-red-400 mb-2">Error</h2>
        <p class="text-red-300">{{ error }}</p>
      </div>
    </main>

    <!-- Map Content -->
    <main v-else class="flex-1 min-h-0 flex flex-col sm:flex-row gap-4 p-4">
      <div v-if="quests.length > 0 || places.length > 0" class="map-height sm:w-64 shrink-0 flex flex-col gap-4 overflow-y-auto">
        <!-- Quests, the places of the active one are marked -->
        <div
          v-if="quests.length > 0"
          class="flex flex-col gap-2"
          role="radiogroup"
          aria-label="Active quest"
        >
          <button
            v-for="quest in quests"
            :key="quest.name"
            type="button"
            role="radio"
            :aria-checked="quest.active"
            class="w-full shrink-0 px-3 py-2 rounded border text-left transition-colors"
            :class="quest.active
              ? 'border-amber-500 bg-amber-900/40'
              : 'border-gray-700 bg-gray-800 text-gray-400 hover:bg-gray-700'"
            @click="activateQuest(quest)"
          >
            <span class="block text-sm font-bold">{{ i18n(quest.title) }}</span>
            <span class="block text-xs text-gray-400">{{ i18n(quest.target) }}</span>
          </button>
        </div>

        <!-- Fast travel -->
        <section v-if="places.length > 0" class="flex flex-col gap-2" aria-labelledby="travel-title">
          <h2 id="travel-title" class="text-sm font-bold text-gray-400">Fast travel</h2>
          <button
            v-for="place in places"
            :key="place.id"
            type="button"
            class="w-full shrink-0 px-3 py-2 rounded border border-gray-700 bg-gray-800 hover:bg-gray-700 text-left text-sm transition-colors disabled:opacity-50"
            :disabled="travelling"
            @click="travel(place)"
          ><span aria-hidden="true" class="text-green-400 mr-2">⚑</span>{{ placeTitle(place) }}</button>
        </section>
      </div>

      <div class="flex-1 min-w-0 flex items-center justify-center">
        <div class="relative inline-block">
          <!-- Map image container -->
          <div class="relative">
            <img
              v-if="mapImageUrl && !mapImageMissing"
              :src="mapImageUrl"
              alt="Map"
              class="map-height max-w-full cursor-crosshair"
              title="Click to set your marker"
              @click="setMarker"
              @error="mapImageMissing = true"
              @load="onMapImageLoad"
            />
            <div v-else class="w-[70vh] max-w-full h-[60vh] flex items-center justify-center text-gray-500">
              There is no map of this area
            </div>
            <!-- Player position overlay (only on home hex) -->
            <div
              v-if="isHome && playerPosition"
              class="absolute pointer-events-none"
              :style="playerOverlayStyle"
            >
              <!-- Crosshair -->
              <div class="relative w-6 h-6">
                <div class="absolute left-1/2 top-0 w-0.5 h-full bg-red-500 -translate-x-1/2"></div>
                <div class="absolute top-1/2 left-0 h-0.5 w-full bg-red-500 -translate-y-1/2"></div>
                <div class="absolute left-1/2 top-1/2 w-2 h-2 bg-red-500 rounded-full -translate-x-1/2 -translate-y-1/2"></div>
              </div>
            </div>
            <!-- Places of the fast travel -->
            <button
              v-for="place in visiblePlaces"
              :key="place.id"
              type="button"
              class="map-marker text-green-700"
              :style="positionStyle(place.x, place.z)"
              :title="`Travel to ${placeTitle(place)}`"
              :aria-label="`Travel to ${placeTitle(place)}`"
              :disabled="travelling"
              @click="travel(place)"
            >⚑</button>
            <!-- Markers, the player can only remove the own ones -->
            <button
              v-for="marker in visibleMarkers"
              :key="marker.id"
              type="button"
              class="map-marker"
              :class="{ 'cursor-help': marker.group !== CUSTOM_GROUP }"
              :style="{ ...positionStyle(marker.x, marker.z), color: marker.color }"
              :title="marker.group === CUSTOM_GROUP ? 'Remove your marker' : i18n(marker.title)"
              @click="removeMarker(marker)"
            >{{ marker.label }}</button>
          </div>

          <!-- Navigation buttons -->
          <!-- NW -->
          <button
            v-if="neighborByEdge('NW')?.canNavigate"
            class="absolute nav-btn nav-nw"
            :title="neighborByEdge('NW')?.title || 'NW'"
            @click="navigateTo(neighborByEdge('NW')!)"
          >NW</button>
          <!-- NE -->
          <button
            v-if="neighborByEdge('NE')?.canNavigate"
            class="absolute nav-btn nav-ne"
            :title="neighborByEdge('NE')?.title || 'NE'"
            @click="navigateTo(neighborByEdge('NE')!)"
          >NE</button>
          <!-- W -->
          <button
            v-if="neighborByEdge('W')?.canNavigate"
            class="absolute nav-btn nav-w"
            :title="neighborByEdge('W')?.title || 'W'"
            @click="navigateTo(neighborByEdge('W')!)"
          >W</button>
          <!-- E -->
          <button
            v-if="neighborByEdge('E')?.canNavigate"
            class="absolute nav-btn nav-e"
            :title="neighborByEdge('E')?.title || 'E'"
            @click="navigateTo(neighborByEdge('E')!)"
          >E</button>
          <!-- SW -->
          <button
            v-if="neighborByEdge('SW')?.canNavigate"
            class="absolute nav-btn nav-sw"
            :title="neighborByEdge('SW')?.title || 'SW'"
            @click="navigateTo(neighborByEdge('SW')!)"
          >SW</button>
          <!-- SE -->
          <button
            v-if="neighborByEdge('SE')?.canNavigate"
            class="absolute nav-btn nav-se"
            :title="neighborByEdge('SE')?.title || 'SE'"
            @click="navigateTo(neighborByEdge('SE')!)"
          >SE</button>

          <!-- Hex coordinates display -->
          <div class="absolute bottom-2 left-2 bg-black/60 text-gray-300 text-xs px-2 py-1 rounded">
            {{ currentQ }}, {{ currentR }}
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { i18n } from '@nimbus/shared';
import { apiService } from '@/services/ApiService';
import { showErrorToast } from '@/utils/toast';
import { useModal } from '@/composables/useModal';
import type { MapMarker } from '@nimbus/shared/generated/dto/MapMarker';
import type { PlayerQuest } from '@nimbus/shared/generated/dto/PlayerQuest';
import type { TravelPlace } from '@nimbus/shared/generated/dto/TravelPlace';

const { isInIFrame, closeModal } = useModal();

/** Group of the markers the player has set */
const CUSTOM_GROUP = 'custom';

interface NeighborInfo {
  edge: string;
  q: number;
  r: number;
  exists: boolean;
  explored: boolean;
  name?: string;
  title?: string;
  canNavigate: boolean;
}

interface HexData {
  q: number;
  r: number;
  name?: string;
  title?: string;
  description?: string;
  exists: boolean;
  /** Asset with the prefix of its collection, missing without a map */
  mapImage?: string | null;
  mapVersion?: number | null;
  neighbors: NeighborInfo[];
  hexCenterX: number;
  hexCenterZ: number;
  hexGridSize: number;
  hexGridWidth: number;
  // Only on home response
  playerWorldX?: number;
  playerWorldZ?: number;
}

const loading = ref(true);
const error = ref<string | null>(null);

const currentQ = ref(0);
const currentR = ref(0);
const homeQ = ref(0);
const homeR = ref(0);
const hexName = ref('');
const hexTitle = ref('');
const neighbors = ref<NeighborInfo[]>([]);

/** Shown on the home hex only */
const playerPosition = ref<{ x: number; z: number } | null>(null);

/** Part of the world the image shows: as wide and high as the hex, north at the top */
const mapArea = ref<{ centerX: number; centerZ: number; width: number; height: number } | null>(null);

const markers = ref<MapMarker[]>([]);
/** In a fixed order, the server has the active one first */
const quests = ref<PlayerQuest[]>([]);
const places = ref<TravelPlace[]>([]);
const travelling = ref(false);

const mapImageWidth = ref(0);
const mapImageHeight = ref(0);

const isHome = computed(() => currentQ.value === homeQ.value && currentR.value === homeR.value);

const mapImageUrl = ref<string | null>(null);
const mapImageMissing = ref(false);

const showMapImage = (data: HexData) => {
  mapArea.value = {
    centerX: data.hexCenterX,
    centerZ: data.hexCenterZ,
    width: data.hexGridWidth,
    height: data.hexGridSize,
  };
  mapImageMissing.value = false;
  mapImageWidth.value = 0;
  mapImageHeight.value = 0;
  mapImageUrl.value = data.mapImage
    ? `${apiService.getBaseUrl()}/control/player/assets/${data.mapImage}?v=${data.mapVersion ?? 0}`
    : null;
};

const positionStyle = (x: number, z: number) => {
  const area = mapArea.value;
  if (!area || mapImageWidth.value === 0 || mapImageHeight.value === 0) {
    return { display: 'none' };
  }
  const percentX = 50 + ((x - area.centerX) / area.width) * 100;
  const percentY = 50 - ((z - area.centerZ) / area.height) * 100;
  return {
    left: `calc(${percentX}% - 12px)`,
    top: `calc(${percentY}% - 12px)`,
  };
};

const playerOverlayStyle = computed(() =>
  playerPosition.value ? positionStyle(playerPosition.value.x, playerPosition.value.z) : { display: 'none' }
);

/** The corners of the image belong to the neighbors. Tolerance in blocks, coordinates are rounded. */
const isInHex = (x: number, z: number, tolerance = 0): boolean => {
  const area = mapArea.value;
  if (!area) return false;
  const dx = Math.abs(x - area.centerX);
  const dz = Math.abs(z - area.centerZ);
  return dx <= area.width / 2 + tolerance && dz <= area.height / 2 - (dx / area.width) * (area.height / 2) + tolerance;
};

const visibleMarkers = computed(() => markers.value.filter(marker => isInHex(marker.x, marker.z, 1)));

const visiblePlaces = computed(() => places.value.filter(place => isInHex(place.x, place.z, 1)));

/** Only the start of the world has no title */
const placeTitle = (place: TravelPlace): string => (place.title ? i18n(place.title) : 'Start');

const loadMarkers = async () => {
  try {
    markers.value = await apiService.get<MapMarker[]>('/control/player/map/markers');
  } catch (err) {
    console.error('[MapPanel] Failed to load markers:', err);
    showErrorToast('Failed to load the markers.');
  }
};

const loadQuests = async () => {
  try {
    const loaded = await apiService.get<PlayerQuest[]>('/control/player/quests');
    quests.value = loaded.sort((a, b) => a.name.localeCompare(b.name));
  } catch (err) {
    console.error('[MapPanel] Failed to load quests:', err);
    showErrorToast('Failed to load the quests.');
  }
};

const activateQuest = async (quest: PlayerQuest) => {
  if (quest.active) return;
  try {
    await apiService.put('/control/player/quests/active', { name: quest.name });
  } catch (err) {
    console.error('[MapPanel] Failed to activate quest:', err);
    showErrorToast('Failed to activate the quest.');
  }
  // Also after an error, the quest may be done in the meantime
  await refresh();
};

const loadPlaces = async () => {
  try {
    places.value = await apiService.get<TravelPlace[]>('/control/player/map/travel');
  } catch (err) {
    console.error('[MapPanel] Failed to load travel places:', err);
    showErrorToast('Failed to load the places to travel to.');
  }
};

const travel = async (place: TravelPlace) => {
  travelling.value = true;
  try {
    await apiService.post('/control/player/map/travel', { id: place.id });
    if (isInIFrame()) {
      closeModal('travel');
    }
  } catch (err) {
    console.error('[MapPanel] Failed to travel:', err);
    showErrorToast('Failed to travel there.');
  } finally {
    travelling.value = false;
  }
};

const refresh = async () => {
  await Promise.all([loadMarkers(), loadQuests(), loadPlaces()]);
};

const setMarker = async (event: MouseEvent) => {
  const area = mapArea.value;
  if (!area) return;

  const image = (event.currentTarget as HTMLImageElement).getBoundingClientRect();
  const x = area.centerX + ((event.clientX - image.left) / image.width - 0.5) * area.width;
  const z = area.centerZ - ((event.clientY - image.top) / image.height - 0.5) * area.height;
  if (!isInHex(x, z)) return;

  try {
    await apiService.post<MapMarker>('/control/player/map/markers', { x: Math.round(x), z: Math.round(z) });
    await loadMarkers();
  } catch (err) {
    console.error('[MapPanel] Failed to set marker:', err);
    showErrorToast('Failed to set the marker.');
  }
};

const removeMarker = async (marker: MapMarker) => {
  if (marker.group !== CUSTOM_GROUP) return;
  try {
    await apiService.delete(`/control/player/map/markers/${encodeURIComponent(marker.id)}`);
    await loadMarkers();
  } catch (err) {
    console.error('[MapPanel] Failed to remove marker:', err);
    showErrorToast('Failed to remove the marker.');
  }
};

const neighborByEdge = (edge: string): NeighborInfo | undefined => {
  return neighbors.value.find(n => n.edge === edge);
};

const navigateTo = async (neighbor: NeighborInfo) => {
  await loadHex(neighbor.q, neighbor.r);
};

const goHome = async () => {
  await loadHome();
};

const onMapImageLoad = (event: Event) => {
  const img = event.target as HTMLImageElement;
  mapImageWidth.value = img.naturalWidth;
  mapImageHeight.value = img.naturalHeight;
};

const loadHome = async () => {
  try {
    loading.value = true;
    error.value = null;

    const data = await apiService.get<HexData>('/control/player/map/home');

    homeQ.value = data.q;
    homeR.value = data.r;
    currentQ.value = data.q;
    currentR.value = data.r;
    hexName.value = data.name || '';
    hexTitle.value = data.title || '';
    showMapImage(data);
    neighbors.value = (data.neighbors || []).map(n => ({
      ...n,
      canNavigate: n.exists && n.explored,
    }));

    playerPosition.value =
      data.playerWorldX !== undefined && data.playerWorldZ !== undefined
        ? { x: data.playerWorldX, z: data.playerWorldZ }
        : null;
  } catch (err) {
    console.error('[MapPanel] Failed to load home:', err);
    error.value = 'Failed to load map data.';
  } finally {
    loading.value = false;
  }
};

const loadHex = async (q: number, r: number) => {
  try {
    loading.value = true;
    error.value = null;

    const data = await apiService.get<HexData>(`/control/player/map/hex?q=${q}&r=${r}`);

    currentQ.value = data.q;
    currentR.value = data.r;
    hexName.value = data.name || '';
    hexTitle.value = data.title || '';
    showMapImage(data);
    neighbors.value = (data.neighbors || []).map(n => ({
      ...n,
      canNavigate: n.exists && n.explored,
    }));
  } catch (err) {
    console.error('[MapPanel] Failed to load hex:', err);
    error.value = 'Failed to load hex data.';
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  loadHome();
  refresh();
  // The map can stay open while the player goes on with a quest
  window.addEventListener('focus', refresh);
});

onUnmounted(() => window.removeEventListener('focus', refresh));
</script>

<style scoped>
/* Tailwind 4: scoped <style> blocks are processed in isolation, so @apply needs
   a @reference to know the utility classes. */
@reference "tailwindcss";

.nav-btn {
  @apply px-3 py-1.5 rounded bg-amber-700/80 hover:bg-amber-600 text-white text-xs font-bold
         transition-colors shadow-lg border border-amber-500/50 backdrop-blur-sm;
}

/* What is left below the header, the panel must not scroll */
.map-height {
  max-height: calc(100vh - 7rem);
}

.map-marker {
  @apply absolute w-6 h-6 flex items-center justify-center text-2xl font-black leading-none cursor-pointer;
  text-shadow: 0 0 3px #fff, 0 0 3px #fff;
}

/* Pointy-top hex navigation button positions */
.nav-nw { top: 5%; left: 5%; }
.nav-ne { top: 5%; right: 5%; }
.nav-w  { top: 50%; left: 0%; transform: translateY(-50%); }
.nav-e  { top: 50%; right: 0%; transform: translateY(-50%); }
.nav-sw { bottom: 5%; left: 5%; }
.nav-se { bottom: 5%; right: 5%; }
</style>

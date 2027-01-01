<template>
  <div class="min-h-screen flex flex-col bg-gray-900 text-gray-100">
    <!-- Header -->
    <header class="bg-gray-800 shadow-lg border-b border-gray-700">
      <div class="container mx-auto px-4 py-4">
        <div class="flex items-center justify-between">
          <div>
            <h1 class="text-2xl font-bold text-red-400">My Chests</h1>
            <p class="text-gray-400 text-sm mt-1">Transfer items between your chests and backpack</p>
          </div>
          <div class="flex gap-2">
            <a href="/controls/panels.html" class="p-2 rounded bg-gray-700 hover:bg-gray-600 transition-colors" title="Back to Panels">
              <svg class="w-6 h-6" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M10 19l-7-7m0 0l7-7m-7 7h18" />
              </svg>
            </a>
          </div>
        </div>
      </div>
    </header>

    <!-- Loading State -->
    <main v-if="state === 'LOADING'" class="flex-1 flex items-center justify-center">
      <div class="text-center">
        <div class="animate-spin rounded-full h-12 w-12 border-b-2 border-red-400 mx-auto"></div>
        <p class="text-gray-400 mt-4">Loading...</p>
      </div>
    </main>

    <!-- Error State -->
    <main v-else-if="state === 'ERROR'" class="flex-1 container mx-auto px-4 py-8">
      <div class="bg-red-900/30 border border-red-700 rounded-lg p-6 text-center">
        <h2 class="text-xl font-bold text-red-400 mb-2">Error</h2>
        <p class="text-red-300">{{ error }}</p>
      </div>
    </main>

    <!-- Active State -->
    <main v-else-if="state === 'ACTIVE'" class="flex-1 container mx-auto px-4 py-6">
      <!-- Transfer Message -->
      <div v-if="transferMessage" class="mb-4 p-3 rounded-lg text-center text-sm font-medium transition-all"
           :class="transferMessage.type === 'success' ? 'bg-green-900/30 text-green-400 border border-green-700' : 'bg-red-900/30 text-red-400 border border-red-700'">
        {{ transferMessage.text }}
      </div>

      <!-- Tabs -->
      <div class="flex mb-4 border-b border-gray-700">
        <button
          @click="activeTab = 'bank'"
          class="px-6 py-2 text-sm font-medium transition-colors border-b-2"
          :class="activeTab === 'bank' ? 'text-red-400 border-red-400' : 'text-gray-400 border-transparent hover:text-gray-300'"
        >
          Bank
          <span class="ml-1 text-xs text-gray-500">({{ bankItems.length }}/{{ bankCapacity }})</span>
        </button>
        <button
          @click="activeTab = 'transfer'"
          class="px-6 py-2 text-sm font-medium transition-colors border-b-2"
          :class="activeTab === 'transfer' ? 'text-amber-400 border-amber-400' : 'text-gray-400 border-transparent hover:text-gray-300'"
        >
          Transfer
          <span class="ml-1 text-xs text-gray-500">({{ transferItems.length }}/{{ transferCapacity }})</span>
        </button>
      </div>

      <div class="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <!-- Left Column: Chest Items -->
        <div>
          <div class="bg-gray-800 rounded-lg shadow-md p-4 border border-gray-700">
            <h2 class="text-lg font-bold mb-3" :class="activeTab === 'bank' ? 'text-red-400' : 'text-amber-400'">
              {{ activeTab === 'bank' ? 'Bank' : 'Transfer' }}
              <span v-if="activeChestCapacity > 0" class="text-sm font-normal text-gray-500 ml-2">
                ({{ activeChestItems.length }}/{{ activeChestCapacity }})
              </span>
            </h2>

            <div v-if="activeChestItems.length === 0" class="text-center py-8 text-gray-500">
              {{ activeTab === 'bank' ? 'Bank' : 'Transfer chest' }} is empty
            </div>

            <div v-else class="grid grid-cols-5 gap-2">
              <div
                v-for="item in activeChestItems"
                :key="'chest-' + item.itemId"
                class="relative w-14 h-14 rounded border-2 cursor-pointer transition-all hover:border-gray-500 flex items-center justify-center bg-gray-700"
                :class="selectedChestItem?.itemId === item.itemId
                  ? (activeTab === 'bank' ? 'border-red-400 shadow-lg shadow-red-400/20' : 'border-amber-400 shadow-lg shadow-amber-400/20')
                  : 'border-gray-600'"
                :title="item.title"
                @click="selectChestItem(item)"
              >
                <img
                  v-if="item.texture"
                  :src="getAssetUrl(item.texture)"
                  :alt="item.title"
                  class="w-10 h-10 object-contain"
                  style="image-rendering: pixelated;"
                  @error="onImageError($event)"
                />
                <span v-else class="text-xs text-gray-400 text-center leading-tight px-1">{{ item.title?.substring(0, 6) }}</span>
                <ItemConditionBar :condition="item.condition" />
                <span
                  v-if="item.amount > 1"
                  class="absolute -bottom-1 -right-1 text-white text-xs font-bold rounded-full w-5 h-5 flex items-center justify-center"
                  :class="activeTab === 'bank' ? 'bg-red-500' : 'bg-amber-500'"
                >{{ item.amount > 99 ? '99+' : item.amount }}</span>
              </div>
            </div>

            <!-- Selected Chest Item Detail -->
            <div v-if="selectedChestItem" class="mt-4 pt-4 border-t border-gray-700">
              <div class="flex items-start gap-3">
                <div class="w-16 h-16 rounded bg-gray-700 border border-gray-600 flex items-center justify-center flex-shrink-0">
                  <img
                    v-if="selectedChestItem.texture"
                    :src="getAssetUrl(selectedChestItem.texture)"
                    :alt="selectedChestItem.title"
                    class="w-12 h-12 object-contain"
                    style="image-rendering: pixelated;"
                    @error="onImageError($event)"
                  />
                  <span v-else class="text-gray-500 text-xs">No icon</span>
                </div>
                <div class="min-w-0 flex-1">
                  <h3 class="font-semibold truncate" :class="activeTab === 'bank' ? 'text-red-300' : 'text-amber-300'">{{ selectedChestItem.title }}</h3>
                  <p class="text-xs text-gray-400">{{ selectedChestItem.itemType || 'Unknown type' }}</p>
                  <p v-if="selectedChestItem.description" class="text-xs text-gray-500 mt-1">{{ selectedChestItem.description }}</p>
                  <ItemValues :item="selectedChestItem" />
                  <p class="text-xs text-gray-500 mt-1">Amount: {{ selectedChestItem.amount }}</p>
                </div>
              </div>
              <div class="mt-3 flex items-center gap-2">
                <input
                  v-model.number="chestTransferAmount"
                  type="number"
                  min="1"
                  :max="selectedChestItem.amount"
                  class="w-20 px-2 py-1 bg-gray-700 border border-gray-600 rounded text-sm text-gray-100 focus:outline-none focus:border-red-400"
                />
                <button
                  @click="transferToBackpack"
                  :disabled="transferring"
                  class="flex-1 px-3 py-1.5 bg-blue-600 text-white rounded hover:bg-blue-500 disabled:bg-gray-600 disabled:text-gray-400 transition-colors text-sm font-medium"
                >
                  To Backpack &rarr;
                </button>
              </div>
            </div>
          </div>
        </div>

        <!-- Right Column: Backpack Items -->
        <div>
          <div class="bg-gray-800 rounded-lg shadow-md p-4 border border-gray-700">
            <h2 class="text-lg font-bold text-blue-400 mb-3">Backpack</h2>

            <div v-if="backpackItems.length === 0" class="text-center py-8 text-gray-500">
              Backpack is empty
            </div>

            <div v-else class="grid grid-cols-5 gap-2">
              <div
                v-for="item in backpackItems"
                :key="'bp-' + item.itemId"
                class="relative w-14 h-14 rounded border-2 transition-all flex items-center justify-center bg-gray-700"
                :class="backpackItemClass(item)"
                :title="isShortcutItem(item.itemId) ? item.title + ' (shortcut)' : item.title"
                @click="selectBackpackItem(item)"
              >
                <img
                  v-if="item.texture"
                  :src="getAssetUrl(item.texture)"
                  :alt="item.title"
                  class="w-10 h-10 object-contain"
                  style="image-rendering: pixelated;"
                  @error="onImageError($event)"
                />
                <span v-else class="text-xs text-gray-400 text-center leading-tight px-1">{{ item.title?.substring(0, 6) }}</span>
                <ItemConditionBar :condition="item.condition" />
                <span
                  v-if="item.amount > 1"
                  class="absolute -bottom-1 -right-1 bg-blue-500 text-white text-xs font-bold rounded-full w-5 h-5 flex items-center justify-center"
                >{{ item.amount > 99 ? '99+' : item.amount }}</span>
              </div>
            </div>

            <!-- Selected Backpack Item Detail -->
            <div v-if="selectedBackpackItem" class="mt-4 pt-4 border-t border-gray-700">
              <div class="flex items-start gap-3">
                <div class="w-16 h-16 rounded bg-gray-700 border border-gray-600 flex items-center justify-center flex-shrink-0">
                  <img
                    v-if="selectedBackpackItem.texture"
                    :src="getAssetUrl(selectedBackpackItem.texture)"
                    :alt="selectedBackpackItem.title"
                    class="w-12 h-12 object-contain"
                    style="image-rendering: pixelated;"
                    @error="onImageError($event)"
                  />
                  <span v-else class="text-gray-500 text-xs">No icon</span>
                </div>
                <div class="min-w-0 flex-1">
                  <h3 class="font-semibold text-blue-300 truncate">{{ selectedBackpackItem.title }}</h3>
                  <p class="text-xs text-gray-400">{{ selectedBackpackItem.itemType || 'Unknown type' }}</p>
                  <p v-if="selectedBackpackItem.description" class="text-xs text-gray-500 mt-1">{{ selectedBackpackItem.description }}</p>
                  <ItemValues :item="selectedBackpackItem" />
                  <p class="text-xs text-gray-500 mt-1">Amount: {{ selectedBackpackItem.amount }}</p>
                </div>
              </div>
              <div class="mt-3 flex items-center gap-2">
                <input
                  v-model.number="backpackTransferAmount"
                  type="number"
                  min="1"
                  :max="selectedBackpackItem.amount"
                  class="w-20 px-2 py-1 bg-gray-700 border border-gray-600 rounded text-sm text-gray-100 focus:outline-none focus:border-blue-400"
                />
                <button
                  @click="transferToChest"
                  :disabled="transferring"
                  class="flex-1 px-3 py-1.5 text-white rounded disabled:bg-gray-600 disabled:text-gray-400 transition-colors text-sm font-medium"
                  :class="activeTab === 'bank' ? 'bg-red-600 hover:bg-red-500' : 'bg-amber-600 hover:bg-amber-500'"
                >
                  &larr; To {{ activeTab === 'bank' ? 'Bank' : 'Transfer' }}
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue';
import { apiService } from '@/services/ApiService';
import ItemConditionBar from '@/components/ItemConditionBar.vue';
import ItemValues from '@/components/ItemValues.vue';
import type { PlayerItem } from '@/types/PlayerItem';

type PanelState = 'LOADING' | 'ERROR' | 'ACTIVE';
type ChestTab = 'bank' | 'transfer';

const state = ref<PanelState>('LOADING');
const error = ref<string | null>(null);
const transferMessage = ref<{ text: string; type: 'success' | 'error' } | null>(null);
const activeTab = ref<ChestTab>('bank');

const worldId = ref('');

const bankItems = ref<PlayerItem[]>([]);
const bankCapacity = ref(0);
const transferItems = ref<PlayerItem[]>([]);
const transferCapacity = ref(0);
const backpackItems = ref<PlayerItem[]>([]);
const shortcutItemIds = ref<Set<string>>(new Set());

const activeChestItems = computed(() => activeTab.value === 'bank' ? bankItems.value : transferItems.value);
const activeChestCapacity = computed(() => activeTab.value === 'bank' ? bankCapacity.value : transferCapacity.value);

const selectedChestItem = ref<PlayerItem | null>(null);
const selectedBackpackItem = ref<PlayerItem | null>(null);
const chestTransferAmount = ref(1);
const backpackTransferAmount = ref(1);
const transferring = ref(false);

// Clear selection when switching tabs
watch(activeTab, () => {
  selectedChestItem.value = null;
  selectedBackpackItem.value = null;
});

const getAssetUrl = (texturePath: string): string => {
  if (!texturePath || !worldId.value) return '';
  return `${apiService.getBaseUrl()}/control/player/assets/${texturePath}`;
};

const onImageError = (event: Event) => {
  const img = event.target as HTMLImageElement;
  img.style.display = 'none';
};

const showMessage = (text: string, type: 'success' | 'error') => {
  transferMessage.value = { text, type };
  setTimeout(() => { transferMessage.value = null; }, 3000);
};

const selectChestItem = (item: PlayerItem) => {
  selectedBackpackItem.value = null;
  if (selectedChestItem.value?.itemId === item.itemId) {
    selectedChestItem.value = null;
  } else {
    selectedChestItem.value = item;
    chestTransferAmount.value = item.amount;
  }
};

const isShortcutItem = (itemId: string): boolean => shortcutItemIds.value.has(itemId);

const backpackItemClass = (item: PlayerItem): string => {
  if (isShortcutItem(item.itemId)) return 'border-red-500 opacity-70 cursor-not-allowed';
  if (selectedBackpackItem.value?.itemId === item.itemId) return 'border-blue-400 shadow-lg shadow-blue-400/20 cursor-pointer hover:border-gray-500';
  return 'border-gray-600 cursor-pointer hover:border-gray-500';
};

const selectBackpackItem = (item: PlayerItem) => {
  if (isShortcutItem(item.itemId)) return;
  selectedChestItem.value = null;
  if (selectedBackpackItem.value?.itemId === item.itemId) {
    selectedBackpackItem.value = null;
  } else {
    selectedBackpackItem.value = item;
    backpackTransferAmount.value = item.amount;
  }
};

const loadChests = async () => {
  try {
    const response = await apiService.get<{
      worldId: string;
      bank: { name: string; title: string; capacity: number; items: PlayerItem[] };
      transfer: { name: string; title: string; capacity: number; items: PlayerItem[] };
      backpack: { items: PlayerItem[] };
      shortcutItemIds: string[];
    }>('/control/player/chest');

    worldId.value = response.worldId || '';
    bankItems.value = response.bank.items || [];
    bankCapacity.value = response.bank.capacity || 0;
    transferItems.value = response.transfer.items || [];
    transferCapacity.value = response.transfer.capacity || 0;
    backpackItems.value = response.backpack?.items || [];
    shortcutItemIds.value = new Set(response.shortcutItemIds || []);
    state.value = 'ACTIVE';
  } catch (err: any) {
    console.error('[ChestPanel] Failed to load chests:', err);
    error.value = err?.response?.data?.error || 'Failed to load chest data.';
    state.value = 'ERROR';
  }
};

const transferToBackpack = async () => {
  if (!selectedChestItem.value || transferring.value) return;
  const amount = Math.max(1, Math.min(chestTransferAmount.value, selectedChestItem.value.amount));
  transferring.value = true;

  try {
    await apiService.post('/control/player/chest/to-backpack', {
      chestType: activeTab.value,
      itemId: selectedChestItem.value.itemId,
      amount,
    });

    selectedChestItem.value = null;
    showMessage(`Transferred ${amount} item(s) to backpack`, 'success');
    await loadChests();
  } catch (err: any) {
    console.error('[ChestPanel] Transfer to backpack failed:', err);
    showMessage(err?.response?.data?.error || 'Transfer failed', 'error');
  } finally {
    transferring.value = false;
  }
};

const transferToChest = async () => {
  if (!selectedBackpackItem.value || transferring.value) return;
  const amount = Math.max(1, Math.min(backpackTransferAmount.value, selectedBackpackItem.value.amount));
  transferring.value = true;

  try {
    await apiService.post('/control/player/chest/to-chest', {
      chestType: activeTab.value,
      itemId: selectedBackpackItem.value.itemId,
      amount,
    });

    selectedBackpackItem.value = null;
    showMessage(`Transferred ${amount} item(s) to ${activeTab.value}`, 'success');
    await loadChests();
  } catch (err: any) {
    console.error('[ChestPanel] Transfer to chest failed:', err);
    showMessage(err?.response?.data?.error || 'Transfer failed', 'error');
  } finally {
    transferring.value = false;
  }
};

onMounted(async () => {
  await loadChests();
});
</script>

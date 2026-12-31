<template>
  <a
    class="btn btn-sm btn-primary gap-1"
    :href="assetService.getModelViewerUrl(worldId, assetPath)"
    target="_blank"
    draggable="false"
    title="Open in 3D viewer"
    @click.stop
    @dblclick.stop
  >
    <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3zm0 9l8-4.5M12 12v9m0-9L4 7.5" />
    </svg>
    3D
  </a>
</template>

<script setup lang="ts">
import { assetService } from '@/services/AssetService';

defineProps<{
  worldId: string;
  assetPath: string;
}>();
</script>

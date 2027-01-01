<template>
  <!-- Lies at the bottom of an item slot, the slot has to be positioned -->
  <div
    v-if="condition !== undefined"
    class="absolute bottom-0.5 left-1 right-1 h-1 bg-gray-900 rounded overflow-hidden pointer-events-none"
  >
    <div class="h-full" :class="conditionBarClass(condition)" :style="{ width: conditionPercent(condition) + '%' }"></div>
  </div>
</template>

<script setup lang="ts">
import { conditionBarClass, conditionPercent } from '@/types/PlayerItem';

defineProps<{ condition?: number }>();
</script>

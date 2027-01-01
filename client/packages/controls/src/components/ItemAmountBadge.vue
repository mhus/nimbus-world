<template>
  <!-- Lies at the corner of an item slot, the slot has to be positioned. The color comes from the class. -->
  <span
    v-if="item.stacked || item.amount > 1"
    class="absolute -bottom-1 -right-1 text-xs font-bold rounded-full min-w-5 h-5 px-1 flex items-center justify-center pointer-events-none"
  >{{ item.amount > 99 ? '99+' : item.amount }}</span>
</template>

<script setup lang="ts">
/** A stack always shows how many it holds, also if it is one. A unique item has no number. */
defineProps<{ item: { amount: number; stacked: boolean } }>();
</script>

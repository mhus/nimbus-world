<template>
  <div v-if="item.condition !== undefined || rows.length > 0" class="mt-2 text-xs space-y-0.5">
    <div v-if="item.condition !== undefined" class="flex justify-between gap-2">
      <span class="text-gray-400">Condition</span>
      <span class="font-medium" :class="conditionTextClass(item.condition)">
        {{ item.condition > 0 ? conditionPercent(item.condition) + '%' : 'Broken' }}
      </span>
    </div>
    <div v-for="row in rows" :key="row.label" class="flex justify-between gap-2">
      <span class="text-gray-400">{{ row.label }}</span>
      <span class="text-gray-200">
        {{ row.text }}
        <span v-if="row.difference" :class="row.better ? 'text-green-400' : 'text-red-400'">({{ row.difference }})</span>
      </span>
    </div>
    <p v-if="compareWith" class="text-gray-500 italic">Compared with worn {{ compareWith.title }}</p>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import { conditionPercent, conditionTextClass } from '@/types/PlayerItem';
import type { DamageType, PlayerItem, PlayerItemValues } from '@/types/PlayerItem';

const props = defineProps<{
  item: PlayerItem;
  /** Worn item, the differences to it are shown */
  compareWith?: PlayerItem;
}>();

interface ValueDefinition {
  key: string;
  read: (values: PlayerItemValues) => number | undefined;
  label: string;
  percent?: boolean;
  lowerIsBetter?: boolean;
  /** Shown after the number, a value with a unit is no bonus */
  unit?: string;
}

const DAMAGE_TYPES: Array<{ type: DamageType; damage: string; defense: string }> = [
  { type: 'physical', damage: 'Damage', defense: 'Defense' },
  { type: 'magical', damage: 'Magic damage', defense: 'Magic defense' },
  { type: 'heat', damage: 'Heat damage', defense: 'Heat defense' },
  { type: 'cold', damage: 'Cold damage', defense: 'Cold defense' },
  { type: 'lightning', damage: 'Lightning damage', defense: 'Lightning defense' },
];

const DEFINITIONS: ValueDefinition[] = [
  ...DAMAGE_TYPES.map(({ type, damage }) => ({ key: `damage.${type}`, read: (v: PlayerItemValues) => v.damage?.[type], label: damage })),
  { key: 'accuracy', read: v => v.accuracy, label: 'Accuracy', percent: true },
  { key: 'critChance', read: v => v.critChance, label: 'Critical hit', percent: true },
  { key: 'rangeMin', read: v => v.rangeMin, label: 'Minimum range', lowerIsBetter: true },
  { key: 'range', read: v => v.range, label: 'Range' },
  { key: 'rangeFalloff', read: v => v.rangeFalloff && -v.rangeFalloff, label: 'Accuracy at full range', percent: true },
  ...DAMAGE_TYPES.map(({ type, defense }) => ({ key: `defense.${type}`, read: (v: PlayerItemValues) => v.defense?.[type], label: defense })),
  { key: 'evasion', read: v => v.evasion, label: 'Evasion', percent: true },
  { key: 'seconds', read: v => v.seconds, label: 'Lasts after use', unit: 's' },
];

const format = (value: number, definition: ValueDefinition): string => {
  const rounded = Math.round((definition.percent ? value * 100 : value) * 10) / 10;
  return `${rounded}${definition.percent ? '%' : definition.unit ?? ''}`;
};

const formatValue = (value: number, definition: ValueDefinition): string =>
  definition.key === 'range' || definition.key === 'rangeMin' || definition.unit ? format(value, definition) : formatSigned(value, definition);

/** Most values are a bonus for the one who uses the item */
const formatSigned = (value: number, definition: ValueDefinition): string =>
  (value > 0 ? '+' : '') + format(value, definition);

const rows = computed(() => {
  const other = props.compareWith?.values;
  const values = DEFINITIONS
    .filter(({ read }) => read(props.item.values) !== undefined || (other && read(other) !== undefined))
    .map(definition => {
      const value = definition.read(props.item.values) ?? 0;
      const delta = other ? value - (definition.read(other) ?? 0) : 0;
      const difference = formatSigned(delta, definition);
      return {
        label: definition.label,
        text: formatValue(value, definition),
        // what is rounded away is no difference
        difference: parseFloat(difference) === 0 ? '' : difference,
        better: definition.lowerIsBetter ? delta < 0 : delta > 0,
      };
    });
  const resistances = Object.entries(props.item.values.resistances ?? {}).map(([type, value]) => ({
    label: `Resistance: ${type}`,
    text: `${value > 0 ? '+' : ''}${Math.round(value * 100)}%`,
    difference: '',
    better: false,
  }));
  return [...values, ...resistances];
});
</script>

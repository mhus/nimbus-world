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
import type { PlayerItem, PlayerItemValues } from '@/types/PlayerItem';

const props = defineProps<{
  item: PlayerItem;
  /** Worn item, the differences to it are shown */
  compareWith?: PlayerItem;
}>();

interface ValueDefinition {
  key: Exclude<keyof PlayerItemValues, 'resistances'>;
  label: string;
  percent?: boolean;
  /** Shown after the number, a value with a unit is no bonus */
  unit?: string;
}

const DEFINITIONS: ValueDefinition[] = [
  { key: 'physicalDamage', label: 'Damage' },
  { key: 'magicalDamage', label: 'Magic damage' },
  { key: 'accuracy', label: 'Accuracy', percent: true },
  { key: 'critChance', label: 'Critical hit', percent: true },
  { key: 'range', label: 'Range' },
  { key: 'physicalDefense', label: 'Defense' },
  { key: 'magicalDefense', label: 'Magic defense' },
  { key: 'evasion', label: 'Evasion', percent: true },
  { key: 'seconds', label: 'Lasts after use', unit: 's' },
];

const format = (value: number, definition: ValueDefinition): string => {
  const rounded = Math.round((definition.percent ? value * 100 : value) * 10) / 10;
  return `${rounded}${definition.percent ? '%' : definition.unit ?? ''}`;
};

const formatValue = (value: number, definition: ValueDefinition): string =>
  definition.key === 'range' || definition.unit ? format(value, definition) : formatSigned(value, definition);

/** Most values are a bonus for the one who uses the item */
const formatSigned = (value: number, definition: ValueDefinition): string =>
  (value > 0 ? '+' : '') + format(value, definition);

const rows = computed(() => {
  const other = props.compareWith?.values;
  const values = DEFINITIONS
    .filter(({ key }) => props.item.values[key] !== undefined || other?.[key] !== undefined)
    .map(definition => {
      const value = props.item.values[definition.key] ?? 0;
      const delta = other ? value - (other[definition.key] ?? 0) : 0;
      const difference = formatSigned(delta, definition);
      return {
        label: definition.label,
        text: formatValue(value, definition),
        // what is rounded away is no difference
        difference: parseFloat(difference) === 0 ? '' : difference,
        better: delta > 0,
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

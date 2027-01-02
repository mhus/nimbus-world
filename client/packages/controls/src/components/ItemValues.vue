<template>
  <div v-if="item.condition !== undefined || rows.length > 0" class="mt-2 text-xs space-y-0.5">
    <div v-if="item.condition !== undefined" class="flex justify-between gap-2">
      <span class="text-gray-400">Condition</span>
      <span class="font-medium" :class="conditionTextClass(item.condition)">
        {{ item.condition > 0 ? conditionPercent(item.condition) + '%' : 'Broken' }}
      </span>
    </div>
    <div v-for="row in rows" :key="row.label + row.text" class="flex justify-between gap-2">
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
import type { DamageType, HitEffect, PlayerItem, PlayerItemValues } from '@/types/PlayerItem';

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
  /** Missing is not the same as 0, so there is nothing to compare with */
  noZero?: boolean;
  /** A size, no bonus */
  unsigned?: boolean;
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
  ...DAMAGE_TYPES.map(({ type, damage }) => ({ key: `damagePercent.${type}`, read: (v: PlayerItemValues) => v.damagePercent?.[type], label: damage, percent: true })),
  { key: 'accuracy', read: v => v.accuracy, label: 'Accuracy', percent: true },
  { key: 'critChance', read: v => v.critChance, label: 'Critical hit', percent: true },
  { key: 'rangeMin', read: v => v.rangeMin, label: 'Minimum range', unsigned: true, lowerIsBetter: true },
  { key: 'range', read: v => v.range, label: 'Range', unsigned: true },
  { key: 'rangeFalloff', read: v => v.rangeFalloff && -v.rangeFalloff, label: 'Accuracy at full range', percent: true },
  { key: 'areaRadius', read: v => v.areaRadius, label: 'Area radius', unsigned: true },
  { key: 'areaDelay', read: v => v.areaDelay, label: 'Warning before the hit', unit: 's', lowerIsBetter: true },
  { key: 'areaDuration', read: v => v.areaDuration, label: 'Area lasts', unit: 's' },
  { key: 'areaInterval', read: v => v.areaInterval, label: 'Damage every', unit: 's', lowerIsBetter: true, noZero: true },
  ...DAMAGE_TYPES.map(({ type, defense }) => ({ key: `defense.${type}`, read: (v: PlayerItemValues) => v.defense?.[type], label: defense })),
  { key: 'evasion', read: v => v.evasion, label: 'Evasion', percent: true },
  { key: 'seconds', read: v => v.seconds, label: 'Lasts after use', unit: 's' },
];

const format = (value: number, definition: ValueDefinition): string => {
  const rounded = Math.round((definition.percent ? value * 100 : value) * 10) / 10;
  return `${rounded}${definition.percent ? '%' : definition.unit ?? ''}`;
};

const formatValue = (value: number, definition: ValueDefinition): string =>
  definition.unsigned || definition.unit ? format(value, definition) : formatSigned(value, definition);

const HIT_EFFECT_LABELS: Record<string, string> = {
  'paralyze.move': 'Hit stops moving',
  'paralyze.fight': 'Hit stops fighting',
};

const formatHitEffect = ({ seconds, chance }: HitEffect): string =>
  `${seconds}s${chance < 1 ? `, chance ${Math.round(chance * 100)}%` : ''}`;

/** Most values are a bonus for the one who uses the item */
const formatSigned = (value: number, definition: ValueDefinition): string =>
  (value > 0 ? '+' : '') + format(value, definition);

const rows = computed(() => {
  const other = props.compareWith?.values;
  const values = DEFINITIONS
    .filter(({ read, noZero }) => read(props.item.values) !== undefined || (other && !noZero && read(other) !== undefined))
    .map(definition => {
      const value = definition.read(props.item.values) ?? 0;
      const otherValue = other && (definition.read(other) ?? (definition.noZero ? undefined : 0));
      const delta = otherValue === undefined ? 0 : value - otherValue;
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
  const hitEffects = (props.item.values.hitEffects ?? []).map(effect => ({
    label: HIT_EFFECT_LABELS[effect.stat] ?? `Hit: ${effect.stat} ${effect.value}`,
    text: formatHitEffect(effect),
    difference: '',
    better: false,
  }));
  const row = (label: string, text: string) => ({ label, text, difference: '', better: false });
  const maxVitals = Object.entries(props.item.values.maxVitals ?? {})
    .map(([vital, value]) => row(`Maximum ${vital}`, `${value > 0 ? '+' : ''}${value}`));
  const shape = props.item.values.shape ? [row('Changes', 'your shape')] : [];
  const costs = Object.entries(props.item.values.costs ?? {}).map(([vital, value]) => row('Costs', `${value} ${vital}`));
  return [...values, ...maxVitals, ...shape, ...hitEffects, ...resistances, ...costs];
});
</script>

<script setup lang="ts">
import ModuleBoard from '../components/ModuleBoard.vue';
import { moduleConfigs } from '../data/featureMap';

const config = moduleConfigs.find((item) => item.id === 'monitoring-trace');
</script>

<template>
  <ModuleBoard v-if="config" :config="config" />
</template>

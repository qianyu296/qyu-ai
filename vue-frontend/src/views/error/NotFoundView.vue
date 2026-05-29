<template>
  <div class="flex min-h-full items-center justify-center px-6 py-16">
    <div class="text-center">
      <div class="text-6xl font-semibold text-gray-900 dark:text-gray-50">404</div>
      <p class="mt-4 text-sm text-gray-500 dark:text-gray-400">
        页面不存在或路由尚未实现。
      </p>
      <RouterLink
        to="/"
        class="mt-6 inline-flex rounded-2xl bg-blue-600 px-4 py-2 text-sm font-medium text-white hover:bg-blue-500"
      >
        返回首页
      </RouterLink>
    </div>
  </div>
</template>

<script setup lang="ts">
import { RouterLink } from 'vue-router'
</script>

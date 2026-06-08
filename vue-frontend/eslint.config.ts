import type { Linter } from 'eslint'

export default [
  {
    ignores: ['dist/**', 'node_modules/**', 'public/static/**'],
  },
] satisfies Linter.Config[]

import type { Prompt } from '@/types'

export interface PromptCommandMatch {
  prompt: Prompt
  command: string
  remainder: string
  expandedContent: string
}

export function normalizePromptCommand(value: string) {
  return value.trim().replace(/^\/+/, '').toLowerCase()
}

export function getPromptCommandQuery(input: string) {
  const normalized = input.replace(/^\s+/, '')
  const match = normalized.match(/^\/([^\s/]*)$/)
  if (!match) {
    return null
  }

  return match[1].toLowerCase()
}

function renderPromptContent(template: string, remainder: string) {
  const content = template.trim()
  if (!remainder) {
    return content
  }

  if (content.includes('{{input}}')) {
    return content.replaceAll('{{input}}', remainder)
  }

  if (content.includes('{{content}}')) {
    return content.replaceAll('{{content}}', remainder)
  }

  if (content.includes('{{query}}')) {
    return content.replaceAll('{{query}}', remainder)
  }

  return `${content}\n\n${remainder}`
}

export function resolvePromptCommand(input: string, prompts: Prompt[]) {
  const trimmed = input.trim()
  if (!trimmed.startsWith('/')) {
    return null
  }

  const tokenMatch = trimmed.match(/^\/([^\s/]+)/)
  if (!tokenMatch) {
    return null
  }

  const command = normalizePromptCommand(tokenMatch[1])
  if (!command) {
    return null
  }

  const prompt = prompts.find((item) => {
    return item.is_active && normalizePromptCommand(item.command) === command
  })
  if (!prompt) {
    return null
  }

  const remainder = trimmed.slice(tokenMatch[0].length).trim()
  return {
    prompt,
    command,
    remainder,
    expandedContent: renderPromptContent(prompt.content, remainder),
  } satisfies PromptCommandMatch
}

export function applyPromptCommandSelection(prompt: Prompt) {
  return `/${normalizePromptCommand(prompt.command)} `
}

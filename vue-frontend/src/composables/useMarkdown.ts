import DOMPurify from 'dompurify'
import hljs from 'highlight.js/lib/core'
import bash from 'highlight.js/lib/languages/bash'
import css from 'highlight.js/lib/languages/css'
import dockerfile from 'highlight.js/lib/languages/dockerfile'
import go from 'highlight.js/lib/languages/go'
import java from 'highlight.js/lib/languages/java'
import javascript from 'highlight.js/lib/languages/javascript'
import json from 'highlight.js/lib/languages/json'
import markdownLanguage from 'highlight.js/lib/languages/markdown'
import python from 'highlight.js/lib/languages/python'
import rust from 'highlight.js/lib/languages/rust'
import sql from 'highlight.js/lib/languages/sql'
import typescript from 'highlight.js/lib/languages/typescript'
import xml from 'highlight.js/lib/languages/xml'
import yaml from 'highlight.js/lib/languages/yaml'
import katex from 'katex'
import { marked, type Tokens } from 'marked'

const renderer = new marked.Renderer()
const languageAliases: Record<string, string> = {
  html: 'xml',
  js: 'javascript',
  md: 'markdown',
  py: 'python',
  sh: 'bash',
  shell: 'bash',
  ts: 'typescript',
  yml: 'yaml',
}

hljs.registerLanguage('bash', bash)
hljs.registerLanguage('css', css)
hljs.registerLanguage('dockerfile', dockerfile)
hljs.registerLanguage('go', go)
hljs.registerLanguage('java', java)
hljs.registerLanguage('javascript', javascript)
hljs.registerLanguage('json', json)
hljs.registerLanguage('markdown', markdownLanguage)
hljs.registerLanguage('python', python)
hljs.registerLanguage('rust', rust)
hljs.registerLanguage('sql', sql)
hljs.registerLanguage('typescript', typescript)
hljs.registerLanguage('xml', xml)
hljs.registerLanguage('yaml', yaml)

function escapeHtml(value: string) {
  return value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

function normalizeLanguage(lang?: string | null) {
  const language = lang?.trim().split(/\s+/)[0].toLowerCase() ?? ''
  return languageAliases[language] ?? language
}

function getLanguageClass(language: string) {
  return language.replace(/[^a-z0-9_-]/g, '')
}

function renderMathBlock(source: string) {
  return katex.renderToString(source, {
    displayMode: true,
    throwOnError: false,
  })
}

function renderMathInline(source: string) {
  return katex.renderToString(source, {
    displayMode: false,
    throwOnError: false,
  })
}

function renderCodeBlock(source: string, language: string) {
  const hasLanguage = Boolean(language && hljs.getLanguage(language))
  const highlighted = hasLanguage ? hljs.highlight(source, { language }).value : escapeHtml(source)
  const languageClass = hasLanguage ? ` language-${getLanguageClass(language)}` : ''
  const languageLabel = language || 'text'

  return [
    '<div class="markdown-code-block">',
    '<div class="markdown-code-header">',
    `<span>${escapeHtml(languageLabel)}</span>`,
    '<button type="button" class="markdown-code-copy" data-copy-code>复制代码</button>',
    '</div>',
    `<pre><code class="hljs${languageClass}">${highlighted}</code></pre>`,
    '</div>',
  ].join('')
}

renderer.code = ({ text, lang }: Tokens.Code) => {
  const language = normalizeLanguage(lang)

  if (language === 'latex' || language === 'math') {
    return `<div class="katex-display">${renderMathBlock(text)}</div>`
  }

  if (language === 'mermaid') {
    return `<div class="mermaid">${escapeHtml(text)}</div>`
  }

  return renderCodeBlock(text, language)
}

renderer.table = ({ header, rows }: Tokens.Table) => {
  const headerHtml = renderer.tablerow({
    text: header.map((cell) => renderer.tablecell(cell)).join(''),
  })
  const bodyHtml = rows.map((row) => renderer.tablerow({
    text: row.map((cell) => renderer.tablecell(cell)).join(''),
  })).join('')

  return [
    '<div class="markdown-table-block">',
    '<table>',
    '<thead>',
    headerHtml,
    '</thead>',
    '<tbody>',
    bodyHtml,
    '</tbody>',
    '</table>',
    '</div>',
  ].join('')
}

marked.setOptions({
  renderer,
  gfm: true,
  breaks: true,
})

function preprocessMathSegment(segment: string) {
  const withBlockMath = segment.replace(/\$\$([\s\S]+?)\$\$/g, (_match, expression: string) => {
    return `\n\n<div class="katex-display">${renderMathBlock(expression.trim())}</div>\n\n`
  })

  return withBlockMath
    .split(/(`[^`\n]+`)/g)
    .map((part) => {
      if (part.startsWith('`') && part.endsWith('`')) {
        return part
      }

      return part.replace(/(^|[^\\$])\$([^\n$]+?)\$/g, (_match, prefix: string, expression: string) => {
        const trimmed = expression.trim()
        return trimmed ? `${prefix}<span class="katex-inline">${renderMathInline(trimmed)}</span>` : _match
      })
    })
    .join('')
}

function preprocessMarkdown(markdown: string) {
  return markdown
    .split(/(```[\s\S]*?```|~~~[\s\S]*?~~~)/g)
    .map((part) => (part.startsWith('```') || part.startsWith('~~~') ? part : preprocessMathSegment(part)))
    .join('')
}

function repairForStreaming(markdown: string) {
  const fences = markdown.match(/```/g) ?? []

  if (fences.length % 2 !== 0) {
    return `${markdown}\n\`\`\``
  }

  return markdown
}

export function useMarkdown() {
  function render(markdown: string) {
    const raw = marked.parse(preprocessMarkdown(markdown)) as string

    return DOMPurify.sanitize(raw, {
      USE_PROFILES: {
        html: true,
        svg: true,
        mathMl: true,
      },
    })
  }

  function renderSafe(markdown: string) {
    return render(repairForStreaming(markdown))
  }

  return {
    render,
    renderSafe,
  }
}

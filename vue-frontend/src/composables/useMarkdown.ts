import DOMPurify from 'dompurify'
import hljs from 'highlight.js'
import katex from 'katex'
import { marked, type Tokens } from 'marked'

const renderer = new marked.Renderer()

function escapeHtml(value: string) {
  return value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

function normalizeLanguage(lang?: string | null) {
  return lang?.trim().split(/\s+/)[0].toLowerCase() ?? ''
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

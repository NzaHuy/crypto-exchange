'use strict';

const ENTITY_MAP = {
  '&amp;': '&',
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&apos;': "'",
};

function decodeEntities(value) {
  return value.replace(/&(amp|lt|gt|quot|apos);/g, (m) => ENTITY_MAP[m] || m);
}

function parseAttributes(attrString) {
  const attrs = {};
  const attrRegex = /([A-Za-z_][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')/g;
  let match;
  while ((match = attrRegex.exec(attrString)) !== null) {
    const rawValue = match[2] !== undefined ? match[2] : match[3];
    attrs[match[1]] = decodeEntities(rawValue);
  }
  return attrs;
}

/**
 * Parses an XML string into a tree of { tag, attrs, children } nodes.
 * Distinguishes direct children from nested elements without external dependencies.
 */
function parseXml(xmlString) {
  if (typeof xmlString !== 'string' || !xmlString.trim()) {
    throw new Error('Empty XML input');
  }

  // Strip comments, CDATA payloads, processing instructions, and DOCTYPE declarations
  const sanitized = xmlString
    .replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<\?[\s\S]*?\?>/g, '')
    .replace(/<!DOCTYPE[\s\S]*?>/gi, '');

  const stack = [];
  let root = null;
  const tagRegex = /<\s*(\/?)\s*([A-Za-z_][\w:.-]*)((?:[^>"']|"[^"]*"|'[^']*')*?)(\/?)\s*>/g;
  let match;

  while ((match = tagRegex.exec(sanitized)) !== null) {
    const [, isClosing, tag, attrString, isSelfClosing] = match;

    if (isClosing) {
      const top = stack.pop();
      if (!top || top.tag !== tag) {
        throw new Error(`Mismatched closing tag </${tag}>`);
      }
      continue;
    }

    const node = {
      tag,
      attrs: parseAttributes(attrString),
      children: [],
    };

    if (stack.length > 0) {
      stack[stack.length - 1].children.push(node);
    } else if (!root) {
      root = node;
    }

    if (!isSelfClosing) {
      stack.push(node);
    }
  }

  if (stack.length > 0) {
    throw new Error(`Unclosed XML tag <${stack[stack.length - 1].tag}>`);
  }
  if (!root) {
    throw new Error('No root XML element found');
  }

  return root;
}

module.exports = { parseXml };

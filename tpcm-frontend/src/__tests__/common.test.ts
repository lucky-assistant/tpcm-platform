import { describe, expect, it, vi } from 'vitest'
import { debounce, findTreeNode, flattenTree, safeJsonParse, throttle } from '@/utils/common'

interface DemoTreeNode {
  id: number
  name: string
  children?: DemoTreeNode[]
}

describe('utils/common', () => {
  it('supports debounce and throttle', () => {
    vi.useFakeTimers()
    const fn = vi.fn()
    const debounced = debounce(fn, 200)
    debounced()
    debounced()
    debounced()
    expect(fn).not.toHaveBeenCalled()
    vi.advanceTimersByTime(200)
    expect(fn).toHaveBeenCalledTimes(1)

    const tf = vi.fn()
    const throttled = throttle(tf, 100)
    throttled()
    throttled()
    expect(tf).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(100)
    throttled()
    expect(tf).toHaveBeenCalledTimes(2)
    vi.useRealTimers()
  })

  it('parses json safely and traverses trees', () => {
    expect(safeJsonParse('{"a":1}', { a: 0 })).toEqual({ a: 1 })
    expect(safeJsonParse('{broken', { a: 0 })).toEqual({ a: 0 })

    const tree: DemoTreeNode[] = [
      {
        id: 1,
        name: 'root',
        children: [
          { id: 2, name: 'child-1' },
          { id: 3, name: 'child-2', children: [{ id: 4, name: 'leaf' }] }
        ]
      }
    ]
    expect(findTreeNode(tree, (n) => n.id === 4)?.name).toBe('leaf')
    expect(findTreeNode(tree, (n) => n.id === 99)).toBeNull()
    expect(flattenTree(tree).map((n) => n.id)).toEqual([1, 2, 3, 4])
  })
})

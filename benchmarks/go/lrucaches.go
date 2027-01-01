// Reads, updates and replaces entries in a cache of recent values.
package main

type Cache struct {
	*linkedMap[int32, int32]
	limit int
}

func (c *Cache) add(key, value int32) {
	if len(c.entries) == c.limit {
		c.remove(c.first.key)
	}
	c.put(key, value)
}

func (c *Cache) set(key, value int32) {
	if found := c.touch(key); found != nil {
		found.value = value
	} else {
		c.add(key, value)
	}
}

func (c *Cache) getOrAdd(key, value int32) int32 {
	if found := c.touch(key); found != nil {
		return found.value
	}
	c.add(key, value)
	return value
}

func round(seed int32) int64 {
	cache := Cache{newLinkedMap[int32, int32](), 1024}
	x := seed
	var sum int64
	for i := range int32(180000) {
		x = (x*1309 + 13849) % 65536
		key := x / 32
		if i%7 == 0 {
			cache.remove(key)
		} else if i%3 == 0 {
			cache.set(key, i)
		} else {
			sum += int64(cache.getOrAdd(key, i))
		}
	}
	for key, value := range cache.all {
		sum = (sum+int64(key))*31%1000000007 + int64(value)
	}
	return sum
}

func main() { rounds(round) }

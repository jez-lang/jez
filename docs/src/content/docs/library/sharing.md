---
title: Sharing data
description: What several Futures can use together, such as values, Shared and Channel.
---

The compiler doesn't let two `Future`s change the same data at once, so a program can't have data races. There are three ways to share:

- Data that can't change needs nothing.
- [`Shared`](#sharing-changeable-data) lets one `Future` at a time work with changeable data.
- A [`Channel`](#channels) hands values from one to another.

## Data in a Future

Data that can't be changed can be shared freely. The compiler rejects a `Future` that uses changeable data from outside, because something else could change it at the same time:

```jez
vl counts = MtMap("a" -> 1)
vl size = Future { counts.size }
print(size.await())
```

```text title="Compiler error"
test.jez:3:11: a Future can't use 'counts', because the content of MtMap[String, Int] can change
vl size = Future { counts.size }
          ^
```

This goes for arrays, `Mt` collections, objects with an `mt` field, and everything that holds one of them. It also goes for the result. For a function or a trait, the compiler looks at everything in the program that can be behind it.

Inside the `Future`, changeable data is fine:

```jez
vl counts = Future {
  vl found = MtMap[String, Int]()
  for (word : "a b a".split(" ")) found[word] = found.get(word).getOrElse(0) + 1
  found.toMap
}
print(counts.await()["a"])
```

```text title="Output"
2
```

An `mt` variable keeps the value that it has when the `Future` starts.

A [`weak vl`](/docs/language/memory/#objects-that-refer-to-each-other) field can be used too. It becomes `None` once no thread uses the object any more, which can happen between two reads. So read it once, and work with what it gave:

```jez
class Shop(vl name: String)
class Order(vl id: Int, from: Shop) { weak vl shop: Shop+ = Some(from) }

fn main(): Unit = {
  vl shop = Shop("Corner")
  vl order = Order(7, shop)
  vl label = Future {
    order.shop match {
      case Some(found) => "${order.id} from ${found.name}"
      case None        => "${order.id}"
    }
  }
  print(label.await())
  print(shop.name)
}
```

```text title="Output"
7 from Corner
Corner
```

Lines from several `Future`s never mix, but their order can differ each time.

## Sharing changeable data

A `Shared` holds changeable data that several `Future`s work with. `use` lets in one of them at a time, and the others wait:

```jez
vl counts = Shared(MtMap[String, Int]())
vl texts = Vector("a b a", "b c", "a c c")
vl all = texts.map(text => Future {
  for (word : text.split(" "))
    counts.use { m => m[word] = m.get(word).getOrElse(0) + 1 }
})
for (work : all) work.await()
print(counts.use { m => m.toMap }["a"])
```

```text title="Output"
3
```

`use` gives back the result of its function. That can't be changeable data, because it would then be used without the lock. So copy it, as with `toMap` above:

```jez
vl counts = Shared(MtMap[String, Int]())
vl all = counts.use { m => m }
print(all.size)
```

```text title="Compiler error"
test.jez:3:10: a 'use' of a Shared can't give back MtMap[String, Int], because the content of MtMap[String, Int] can change
vl all = counts.use { m => m }
         ^
```

The function can't use changeable data from outside either. The same goes for the start value, so create it inside the brackets, as in `Shared(MtMap[String, Int]())`. For more than one line, there is `Shared { ... }`.

Do only what needs the data inside `use`, and calculate the rest before. These rules help:

- Waiting inside `use`, such as with `await`, `sleep`, `input` or a channel, is an error of the compiler, because all others would have to wait too.
- What belongs together goes into one `use`. Between two of them, others can change the data.
- A `use` of the same `Shared` inside its own `use` stops the program with a message.

:::caution
Two `Future`s can lock each other out forever if both have a `use` inside a `use`, one of them `a` and then `b`, and the other `b` and then `a`. Always take them in the same order, or put the data into one `Shared`.
:::

## Channels

A `Channel` takes values from some `Future`s to others. `send` puts a value in, and each value goes to one receiver only, in the order in which they were sent:

```jez
vl numbers = Channel[Int](10)
vl sender = Future {
  for (n : 1 to 4) numbers.send(n * n)
  numbers.close()
}
for (n : numbers) print(n)
sender.await()
```

```text title="Output"
1
4
9
16
```

The number in brackets says how many values can wait in the channel. `send` waits while it is full, so a fast sender can't fill the memory.

| | |
| --- | --- |
| `c.send(x)` | Puts a value in. In a closed channel, this stops the program. |
| `c.receive()` | Waits for the next value. It is a `T+`, which is `None` once the channel is closed and empty. |
| `for (x : c)` | Receives until then. With `yield`, it gives a `Vector`. |
| `c.close()` | Says that no more values will come. Those that are in there can still be received. |

Several `Future`s can share work by receiving from the same channel:

```jez
vl texts = Channel[String](5)
vl sizes = Channel[Int](5)
vl workers = (1 to 3).map(i => Future {
  for (text : texts) sizes.send(text.size)
})
vl sender = Future {
  for (i : 1 to 100) texts.send("text $i")
  texts.close()
  for (worker : workers) worker.await()
  sizes.close()
}
mt sum = 0
for (size : sizes) sum += size
print(sum)
sender.await()
```

```text title="Output"
692
```

Whoever knows that nothing else will be sent closes the channel. With several senders, that is the one that waits for all of them, as above.

The values can't be changeable data, because the sender could still change them:

```jez
vl lists = Channel[MtVector[Int]](1)
lists.close()
```

```text title="Compiler error"
test.jez:2:12: a Channel can't take MtVector[Int], because the content of MtVector[Int] can change
vl lists = Channel[MtVector[Int]](1)
           ^
```

## Programs that are stuck

If `main` and every `Future` wait for each other, nothing can ever go on. The program then stops, and says where `main` waits:

```jez
vl numbers = Channel[Int](1)
numbers.send(1)
numbers.send(2)
```

```text title="The program stops"
test.jez:4:1: the program is stuck, because everything waits for something else
```

As long as one of them works, sleeps, or waits for `input` or a file, the program goes on.

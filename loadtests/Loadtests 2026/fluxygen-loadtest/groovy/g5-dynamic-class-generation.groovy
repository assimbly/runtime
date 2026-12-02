// G5: class generator. The sandbox blocks GroovyShell, GroovyClassLoader and Eval, but gives
// scripts its own evaluate(String), compiled with the sandbox transformer. The source text is
// different on every call, so every evaluate() compiles a brand-new script class (plus one class
// per closure) in a fresh classloader, and nothing can come from a cache.
// Watch Metaspace, loaded class count and compile CPU. The classes become garbage again after
// each run, so Metaspace should sawtooth.
//
// Needs a custom-components sandbox build that supports evaluate() (Oct 27 2026 or later).

int iterations = 25
long sum = 0
def rnd = new Random()

for (int i = 0; i < iterations; i++) {
    def src = """
        def k = ${i}
        def tweak = { int x -> x * k + ${rnd.nextInt(97)} }
        int total = 0
        for (int n = 1; n <= 50; n++) { total += tweak(n) }
        total
    """
    sum += evaluate(src)
}

exchange.message.setHeader('X-Groovy-ClassGenSum', sum)

result = sum

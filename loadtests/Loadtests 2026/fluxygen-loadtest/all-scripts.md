# Fluxygen load test scripts, revision 2 (paste-ready)

## Simple (Set Body step)

### s1-hash-body
```
${hash(${body},SHA-256)}
```

### s2-replace-text
```
${replace('Autumn','Winter')}
```

### s3-body-one-line
```
${bodyOneLine}
```

### s4-header-value
```
${uuid}-${date:now:yyyyMMddHHmmssSSS}-${random(1000000)}-${threadName}
```

### s5-xpath
```
${xpath(/users/user[1000]/email)}
```

## Groovy (Script step)

### g1-xmlslurper-stats
```groovy
import groovy.xml.XmlSlurper

// G1: XmlSlurper over the full 1 MB document.
// Builds a GPathResult for ~3000 <user> elements, then aggregates over it.
// Watch: heap churn from the parsed tree plus the per-user GStrings/maps.

def xml  = exchange.message.getBody(String)
def root = new XmlSlurper().parseText(xml)
def users = root.user

def byDomain = [:].withDefault { 0 }
def longestName = ''

users.each { u ->
    def email = u.email.text()
    byDomain[email.substring(email.indexOf('@') + 1).toLowerCase()]++

    def full = "${u.firstName.text()} ${u.lastName.text()}".toString()
    if (full.length() > longestName.length()) {
        longestName = full
    }
}

def top = byDomain.max { it.value }

exchange.message.setHeader('X-Groovy-UserCount', users.size())
exchange.message.setHeader('X-Groovy-TopDomain', top.key)

result = "users=${users.size()} topDomain=${top.key}(${top.value}) longestName=${longestName}".toString()
```

### g2-xmlparser-stringbuilder
```groovy
import groovy.xml.XmlParser
import groovy.xml.XmlUtil

// G2: XmlParser (mutable Node tree) -> StringBuilder (new XML document).
// Sandbox-friendly replacement for the MarkupBuilder version: MarkupBuilder DSL calls
// go through invokeMethod, which older sandbox builds deny.
// Heavier than G1: a Node tree, a growing StringBuilder and a final ~650 KB String
// are all alive at the same time.

def xml  = exchange.message.getBody(String)
def root = new XmlParser().parseText(xml)

def out = new StringBuilder(xml.length())
out.append("<directory source='fluxygen-loadtest' count='").append(root.user.size()).append("'>\n")

root.user.each { u ->
    def name = u.lastName.text().toUpperCase() + ', ' + u.firstName.text()
    out.append("  <entry id='").append(u.id.text()).append("'>\n")
    out.append("    <name>").append(XmlUtil.escapeXml(name)).append("</name>\n")
    out.append("    <mail>").append(XmlUtil.escapeXml(u.email.text().toLowerCase())).append("</mail>\n")
    out.append("    <tel>").append(u.phone.text().replaceAll(/\D/, '')).append("</tel>\n")
    out.append("  </entry>\n")
}
out.append("</directory>\n")

exchange.message.setHeader('X-Groovy-OutputLength', out.length())

result = out.toString()
```

### g3-hash-and-encode
```groovy
import java.security.MessageDigest

// G3: byte-level work on the whole body: 3 digests, a 10x chained digest, Base64 encode + decode.
// Allocates a 1 MB byte[], a ~1.33 MB Base64 String and a decoded 1 MB byte[] per call.
// CPU-bound more than heap-bound.
//
// GZIP is left out on purpose: java.io.ByteArrayOutputStream and java.util.zip.* are not in the
// sandbox whitelist. To bring it back, add these two lines to ~/.assimbly/groovy/whitelist.conf
//   java.io.ByteArrayOutputStream#*
//   java.util.zip.GZIPOutputStream#*
// and then add:
//   def bos = new java.io.ByteArrayOutputStream()
//   new java.util.zip.GZIPOutputStream(bos).with { write(bytes); close() }

def text  = exchange.message.getBody(String)
def bytes = text.getBytes('UTF-8')

def hex = { String algo ->
    MessageDigest.getInstance(algo).digest(bytes).encodeHex().toString()
}

def sha256 = hex('SHA-256')
def md5    = hex('MD5')
def sha512 = hex('SHA-512')

def md = MessageDigest.getInstance('SHA-256')
10.times { md.update(bytes) }
def sha256x10 = md.digest().encodeHex().toString()

def b64     = bytes.encodeBase64().toString()
def decoded = b64.decodeBase64()

exchange.message.setHeader('X-Groovy-SHA256', sha256)
exchange.message.setHeader('X-Groovy-MD5', md5)
exchange.message.setHeader('X-Groovy-SHA512', sha512)
exchange.message.setHeader('X-Groovy-SHA256x10', sha256x10)
exchange.message.setHeader('X-Groovy-Base64Length', b64.length())
exchange.message.setHeader('X-Groovy-DecodedBytes', decoded.size())

result = sha256
```

### g4-regex-text-processing
```groovy
// G4: regex + closures + collections on the raw text.
//  - replaceAll with a closure: closure invoked once per <email> (~3000x)
//  - readLines(): ~24k small Strings
//  - sort(false): O(n log n) on a copy of the line list
// Watch: lots of short-lived small objects (young-gen GC pressure).

def text = exchange.message.getBody(String)

def masked = text.replaceAll(/<email>([^@<]+)@([^<]+)<\/email>/) { all, user, domain ->
    "<email>${user.reverse()}@${domain.toUpperCase()}</email>"
}

def lines = text.readLines()

def tagCounts = [:].withDefault { 0 }
lines.each { line ->
    def m = line =~ /<(\w+)>/
    if (m.find()) {
        tagCounts[m.group(1)]++
    }
}

def sortedLines = lines.sort(false) { it.trim() }

exchange.message.setHeader('X-Groovy-LineCount', lines.size())
exchange.message.setHeader('X-Groovy-FirstSorted', sortedLines[0].trim())
exchange.message.setHeader('X-Groovy-TagCounts', tagCounts.toString())

result = masked
```

### g5-dynamic-class-generation
```groovy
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
```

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

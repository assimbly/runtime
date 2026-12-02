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

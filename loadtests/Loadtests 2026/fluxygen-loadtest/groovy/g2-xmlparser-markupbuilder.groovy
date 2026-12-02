import groovy.xml.MarkupBuilder
import groovy.xml.XmlParser

// G2: XmlParser (mutable Node tree) -> MarkupBuilder (new XML document).
// Heavier than G1: a Node tree, a growing StringWriter buffer and a final
// ~650 KB String copy (the new document) are all alive at the same time.

def xml  = exchange.message.getBody(String)
def root = new XmlParser().parseText(xml)

def writer = new StringWriter(xml.length() * 2)
def mb = new MarkupBuilder(writer)

mb.directory(source: 'fluxygen-loadtest', count: root.user.size()) {
    root.user.each { u ->
        entry(id: u.id.text()) {
            name("${u.lastName.text().toUpperCase()}, ${u.firstName.text()}")
            mail(u.email.text().toLowerCase())
            tel(u.phone.text().replaceAll(/\D/, ''))
        }
    }
}

exchange.message.setHeader('X-Groovy-OutputLength', writer.buffer.length())

result = writer.toString()

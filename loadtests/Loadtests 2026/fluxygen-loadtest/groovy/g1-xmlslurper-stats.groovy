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

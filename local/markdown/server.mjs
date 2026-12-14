// The Lambda's handler behind a plain HTTP server: POST {"markdown": "...", "output": "html|plain"} -> {"result": "..."}
import http from 'node:http'
import { handler } from './index.mjs'

http
  .createServer((req, res) => {
    let body = ''
    // Decodes across chunks, so a character split between two reads stays whole
    req.setEncoding('utf8')
    req.on('data', chunk => (body += chunk))
    req.on('end', async () => {
      const out = await handler({ body })
      res.writeHead(out.statusCode, out.headers)
      res.end(out.body)
    })
  })
  .listen(8089)

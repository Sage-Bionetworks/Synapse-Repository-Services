// The Lambda's handler behind a plain HTTP server: POST {"markdown": "...", "output": "html|plain"} -> {"result": "..."}
import http from 'node:http'
import { handler } from './index.mjs'

http
  .createServer((req, res) => {
    let body = ''
    req.on('data', chunk => (body += chunk))
    req.on('end', async () => {
      const out = await handler({ body })
      res.writeHead(out.statusCode, out.headers)
      res.end(out.body)
    })
  })
  .listen(8089)

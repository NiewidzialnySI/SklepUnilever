"use strict";
const r = require("./rewrite");

const enc = "aHR0cHM6Ly9za2xlcGZpcm1vd3l1bmlsZXZlci5wbC8~";
const path = "/checkout/cart/add/uenc/" + enc + "/product/3769/";
console.log("uenc", r.rewriteOutgoingRequestUrl(path));

const mageInit =
  'data-mage-init="{\n' +
  '                &quot;Magento_Checkout/js/proceed-to-checkout&quot;:{\n' +
  '                    &quot;checkoutUrl&quot;:&quot;https\\u003A\\u002F\\u002Fsklepfirmowyunilever.pl\\u002Fcheckout\\u002F&quot;\n' +
  '                }\n' +
  '            }"';
const html = "<head></head><button " + mageInit + "></button>";
const out = r.rewriteBodyText(html, { formKey: "abc" });
console.log(
  "unicode_ok",
  out.includes("sklepunilever-app.web.app") &&
    !/sklepfirmowyunilever\\.pl|sklepfirmowyunilever\.pl/i.test(
      out.replace(/data-pc-proxy-base[\s\S]*?<\/script>/, "")
    )
);
console.log(
  "snippet",
  (out.match(/checkoutUrl[^"]*"[^"]+"/) || ["?"])[0]
);
console.log("has_click_hook", out.includes("proceed-to-checkout"));

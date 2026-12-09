const crypto=require("crypto");
const admin=require("firebase-admin");
admin.initializeApp({databaseURL:"https://sklepunilever-app-default-rtdb.europe-west1.firebasedatabase.app"});
const {getDatabase}=require("firebase-admin/database");
const HMAC=process.env.PC_PROXY_HMAC_SECRET||"";
if(!HMAC||HMAC.length<32){console.error("Ustaw PC_PROXY_HMAC_SECRET (min. 32 znaki)");process.exit(1);}
const cookies=process.env.JAR_COOKIES;
(async()=>{
  const sid=crypto.randomBytes(16).toString("hex");
  const expiresAt=Date.now()+3*60*60*1000;
  await getDatabase().ref("pc_proxy_jars/"+sid).set({
    cookies,
    expiresAt,
    sessionId:"restore-checkout",
    updatedAt:Date.now()
  });
  const token=sid+"."+crypto.createHmac("sha256",HMAC).update(sid).digest("base64url");
  console.log("SID="+sid);
  console.log("TOKEN="+token);
  console.log("ENTER=https://sklepunilever-app.web.app/sklep/enter?t="+encodeURIComponent(token));
  process.exit(0);
})().catch(e=>{console.error(e);process.exit(1);});

import tokens from '../../packages/design-tokens/tokens.css';
import {handle} from './handler.mjs';
export default {fetch(request,env){return handle(request,env,fetch,tokens);}};
